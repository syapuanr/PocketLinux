package com.pocketlinux

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import kotlinx.coroutines.*
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * SetupActivity — dua fase:
 *
 * FASE 1 (distroSelect): User pilih distro Alpine / Debian / Ubuntu
 * FASE 2 (installing): Download proot + rootfs, ekstrak, konfigurasi
 */
class SetupActivity : AppCompatActivity() {

    private val TAG = "PocketLinux-Setup"
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // Views fase 1
    private lateinit var viewSelect: View
    private lateinit var tvArchInfo: TextView
    private lateinit var cardAlpine: View
    private lateinit var cardDebian: View
    private lateinit var cardUbuntu: View

    // Views fase 2
    private lateinit var viewInstall: View
    private lateinit var tvInstallTitle: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvDetail: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var btnRetry: Button

    private lateinit var manager: BootstrapManager
    private var selectedDistro: BootstrapManager.Distro = BootstrapManager.Distro.ALPINE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)

        manager = BootstrapManager(this)

        // Views fase 1
        viewSelect   = findViewById(R.id.viewSelect)
        tvArchInfo   = findViewById(R.id.tvArchInfo)
        cardAlpine   = findViewById(R.id.cardAlpine)
        cardDebian   = findViewById(R.id.cardDebian)
        cardUbuntu   = findViewById(R.id.cardUbuntu)

        // Views fase 2
        viewInstall     = findViewById(R.id.viewInstall)
        tvInstallTitle  = findViewById(R.id.tvInstallTitle)
        tvStatus        = findViewById(R.id.tvStatus)
        tvDetail        = findViewById(R.id.tvDetail)
        progressBar     = findViewById(R.id.progressBar)
        btnRetry        = findViewById(R.id.btnRetry)

        tvArchInfo.text = "Arsitektur: ${manager.getArchitecture()}"

        setupDistroCards()

        btnRetry.setOnClickListener {
            btnRetry.visibility = View.GONE
            manager.resetInstallation()
            startInstall()
        }

        // Mulai di fase 1
        showPhase1()
    }

    // -------------------------------------------------------
    // Fase 1: Pilih Distro
    // -------------------------------------------------------

    private fun setupDistroCards() {
        val distros = listOf(
            Triple(cardAlpine, BootstrapManager.Distro.ALPINE,
                   Triple(R.id.tvAlpineName, R.id.tvAlpineVersion, R.id.tvAlpineDesc)),
            Triple(cardDebian, BootstrapManager.Distro.DEBIAN,
                   Triple(R.id.tvDebianName, R.id.tvDebianVersion, R.id.tvDebianDesc)),
            Triple(cardUbuntu, BootstrapManager.Distro.UBUNTU,
                   Triple(R.id.tvUbuntuName, R.id.tvUbuntuVersion, R.id.tvUbuntuDesc)),
        )

        distros.forEach { (card, distro, ids) ->
            val (nameId, versionId, descId) = ids
            (card.findViewById<TextView>(nameId)).text = "${distro.emoji}  ${distro.displayName}"
            (card.findViewById<TextView>(versionId)).text =
                "${distro.version}  •  ~${distro.approxSizeMB}MB  •  ${distro.packageManager}"
            (card.findViewById<TextView>(descId)).text = distro.description

            card.setOnClickListener {
                selectedDistro = distro
                highlightCard(card)
            }
        }

        // Default highlight Alpine
        highlightCard(cardAlpine)

        // Tombol install
        findViewById<Button>(R.id.btnInstall).setOnClickListener {
            manager.selectedDistro = selectedDistro
            showPhase2()
            startInstall()
        }
    }

    private fun highlightCard(selected: View) {
        listOf(cardAlpine, cardDebian, cardUbuntu).forEach { card ->
            val isSelected = card == selected
            card.alpha = if (isSelected) 1.0f else 0.45f
            card.scaleX = if (isSelected) 1.02f else 1.0f
            card.scaleY = if (isSelected) 1.02f else 1.0f
        }
    }

    private fun showPhase1() {
        viewSelect.visibility  = View.VISIBLE
        viewInstall.visibility = View.GONE
    }

    // -------------------------------------------------------
    // Fase 2: Install
    // -------------------------------------------------------

    private fun showPhase2() {
        viewSelect.visibility  = View.GONE
        viewInstall.visibility = View.VISIBLE
        tvInstallTitle.text = "Menginstall ${selectedDistro.displayName}…"
    }

    private fun startInstall() {
        progressBar.visibility  = View.VISIBLE
        progressBar.isIndeterminate = true
        btnRetry.visibility     = View.GONE
        tvDetail.text           = "Arch: ${manager.getArchitecture()}"

        scope.launch {
            try {
                withContext(Dispatchers.IO) {

                    log("Mempersiapkan direktori…")
                    manager.binDir.mkdirs()
                    manager.rootfsDir.mkdirs()
                    manager.homeDir.mkdirs()
                    manager.tmpDir.mkdirs()

                    // 1. Download proot
                    log("Mengunduh proot-static…")
                    val prootUrl = manager.getProotDownloadUrl()
                    downloadFile(prootUrl, manager.prootBin) { p ->
                        updateProgress("Mengunduh proot… $p%", p)
                    }
                    manager.prootBin.setExecutable(true, false)
                    log("✓ proot OK (${manager.prootBin.length() / 1024}KB)")

                    // 2. Download rootfs
                    val ext = manager.getRootfsFileExt()
                    val rootfsFile = File(manager.filesDir, "rootfs.$ext")
                    val distroName = manager.selectedDistro.displayName
                    log("Mengunduh $distroName rootfs…")
                    downloadFile(manager.getRootfsDownloadUrl(), rootfsFile) { p ->
                        updateProgress("Mengunduh $distroName… $p%", p)
                    }
                    log("✓ Download selesai (${rootfsFile.length() / 1024 / 1024}MB)")

                    // 3. Ekstrak
                    log("Mengekstrak rootfs…")
                    updateProgress("Mengekstrak…", -1)
                    when (ext) {
                        "tar.gz"  -> extractTarGz(rootfsFile, manager.rootfsDir)
                        "tar.xz"  -> extractTarXz(rootfsFile, manager.rootfsDir)
                        else      -> extractTarGz(rootfsFile, manager.rootfsDir)
                    }
                    rootfsFile.delete()
                    log("✓ Ekstrak selesai")

                    // 4. Konfigurasi
                    log("Konfigurasi sistem…")
                    configureSystem()
                    log("✓ Selesai!")
                }

                delay(600)
                startActivity(Intent(this@SetupActivity, TerminalActivity::class.java))
                finish()

            } catch (e: Exception) {
                Log.e(TAG, "Install gagal", e)
                withContext(Dispatchers.Main) {
                    tvStatus.text = "❌ Instalasi gagal"
                    tvDetail.text = "${e.message}\n\nPastikan koneksi internet aktif, lalu tekan Coba Lagi."
                    progressBar.visibility = View.GONE
                    btnRetry.visibility = View.VISIBLE
                }
            }
        }
    }

    // -------------------------------------------------------
    // Helpers
    // -------------------------------------------------------

    private suspend fun log(msg: String) = withContext(Dispatchers.Main) {
        tvStatus.text = msg
        Log.i(TAG, msg)
    }

    private suspend fun updateProgress(msg: String, progress: Int) = withContext(Dispatchers.Main) {
        tvStatus.text = msg
        if (progress >= 0) {
            progressBar.isIndeterminate = false
            progressBar.progress = progress
        } else {
            progressBar.isIndeterminate = true
        }
    }

    private fun downloadFile(urlStr: String, dest: File, onProgress: ((Int) -> Unit)? = null) {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.apply {
            connectTimeout = 20000
            readTimeout    = 60000
            instanceFollowRedirects = true
            connect()
        }

        // Handle redirect manual untuk HTTP → HTTPS
        if (conn.responseCode in 300..399) {
            val redirectUrl = conn.getHeaderField("Location")
            conn.disconnect()
            downloadFile(redirectUrl, dest, onProgress)
            return
        }

        if (conn.responseCode != 200) {
            throw IOException("HTTP ${conn.responseCode} saat download: $urlStr")
        }

        val total = conn.contentLengthLong
        var downloaded = 0L

        BufferedInputStream(conn.inputStream, 65536).use { input ->
            FileOutputStream(dest).use { output ->
                val buf = ByteArray(65536)
                var n: Int
                while (input.read(buf).also { n = it } != -1) {
                    output.write(buf, 0, n)
                    downloaded += n
                    if (total > 0) onProgress?.invoke((downloaded * 100 / total).toInt())
                }
            }
        }
        conn.disconnect()
    }

    private fun extractTar(tarStream: TarArchiveInputStream, destDir: File) {
        var entry: TarArchiveEntry? = tarStream.nextTarEntry
        var count = 0
        while (entry != null) {
            val outFile = File(destDir, entry.name)
            when {
                entry.isDirectory -> outFile.mkdirs()

                entry.isSymbolicLink -> {
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        try {
                            outFile.parentFile?.mkdirs()
                            java.nio.file.Files.createSymbolicLink(
                                outFile.toPath(),
                                java.nio.file.Paths.get(entry.linkName)
                            )
                        } catch (_: Exception) {}
                    }
                }

                entry.isLink -> {
                    val target = File(destDir, entry.linkName)
                    try {
                        outFile.parentFile?.mkdirs()
                        if (target.exists()) target.copyTo(outFile, overwrite = true)
                    } catch (_: Exception) {}
                }

                else -> {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        BufferedOutputStream(fos, 65536).use { bos ->
                            val buf = ByteArray(65536)
                            var n: Int
                            while (tarStream.read(buf).also { n = it } != -1) bos.write(buf, 0, n)
                        }
                    }
                    if (entry.mode and 0b001001001 != 0) outFile.setExecutable(true, false)
                    if (entry.mode and 0b010010010 != 0) outFile.setWritable(true, false)
                }
            }
            count++
            entry = tarStream.nextTarEntry
        }
        Log.i(TAG, "Extracted $count entries")
    }

    private fun extractTarGz(file: File, destDir: File) {
        TarArchiveInputStream(GZIPInputStream(BufferedInputStream(FileInputStream(file), 65536)))
            .use { extractTar(it, destDir) }
    }

    private fun extractTarXz(file: File, destDir: File) {
        TarArchiveInputStream(XZCompressorInputStream(BufferedInputStream(FileInputStream(file), 65536)))
            .use { extractTar(it, destDir) }
    }

    private fun configureSystem() {
        val rootfs = manager.rootfsDir

        // DNS
        File(rootfs, "etc/resolv.conf").writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")

        // Hosts
        File(rootfs, "etc/hosts").writeText("127.0.0.1   localhost\n::1         localhost\n")

        // MOTD
        File(rootfs, "etc/motd").writeText(manager.getMotd())

        // Shell profile
        val profileDir = File(rootfs, "etc/profile.d")
        profileDir.mkdirs()
        File(profileDir, "pocketlinux.sh").apply {
            writeText(manager.getShellProfile())
            setExecutable(true, false)
        }

        // .bashrc atau .profile di /root (akan ter-bind ke homeDir)
        manager.homeDir.mkdirs()
        val rcFile = when (manager.selectedDistro) {
            BootstrapManager.Distro.ALPINE -> File(manager.homeDir, ".profile")
            else -> File(manager.homeDir, ".bashrc")
        }
        if (!rcFile.exists()) rcFile.writeText(manager.getShellProfile())

        // Debian/Ubuntu: disable auto-apt update prompt
        if (manager.selectedDistro != BootstrapManager.Distro.ALPINE) {
            File(rootfs, "etc/apt/apt.conf.d/99pocketlinux").apply {
                parentFile?.mkdirs()
                writeText("APT::Sandbox::User \"root\";\nAPT::Get::Assume-Yes \"false\";\n")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
