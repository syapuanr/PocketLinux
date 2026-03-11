package com.pocketlinux

import android.content.Context
import android.util.Log
import java.io.IOException
import java.io.OutputStream

/**
 * Mengelola satu sesi terminal Linux via proot.
 *
 * Flow:
 * 1. Coba buat PTY (pseudo-terminal) via JNI
 * 2. Fork child process yang menjalankan proot + Alpine shell
 * 3. Baca output dari master PTY, kirim ke callback
 * 4. Terima input dari callback, tulis ke master PTY
 *
 * Fallback: jika PTY gagal, gunakan Process stdin/stdout biasa
 * (lebih terbatas tapi tetap fungsional untuk perintah dasar)
 */
class TerminalSession(private val context: Context) {

    private val TAG = "PocketLinux-Session"

    private var masterFd = -1
    private var childPid = -1
    private var readThread: Thread? = null
    private var fallbackProcess: Process? = null
    private var fallbackOutput: OutputStream? = null
    private var useFallback = false

    /** Callback dipanggil saat ada output dari shell */
    var onOutput: ((ByteArray) -> Unit)? = null

    /** Callback dipanggil saat shell exit */
    var onExit: ((Int) -> Unit)? = null

    val isRunning: Boolean
        get() {
            return if (useFallback) {
                fallbackProcess?.let {
                    try { it.exitValue(); false }
                    catch (e: IllegalThreadStateException) { true }
                } ?: false
            } else {
                childPid > 0 && PtyHelper.isProcessAlive(childPid)
            }
        }

    /**
     * Mulai sesi terminal
     */
    fun start() {
        val manager = BootstrapManager(context)
        manager.homeDir.mkdirs()
        manager.tmpDir.mkdirs()

        val command = manager.buildProotCommand()
        val env = manager.buildEnvironment()

        Log.i(TAG, "Arch: ${manager.getArchitecture()}")
        Log.i(TAG, "proot: ${command.joinToString(" ")}")

        // Coba PTY dulu
        val ptyFd = try { PtyHelper.createPty() } catch (e: Exception) { -1 }

        if (ptyFd > 0) {
            Log.i(TAG, "Using PTY mode (fd=$ptyFd)")
            startWithPty(ptyFd, command, env, manager)
        } else {
            Log.w(TAG, "PTY unavailable, falling back to pipe mode")
            startWithPipe(command, env)
        }
    }

    // -------------------------------------------------------
    // PTY Mode (full interactive terminal)
    // -------------------------------------------------------

    private fun startWithPty(
        ptyFd: Int,
        command: Array<String>,
        env: Array<String>,
        manager: BootstrapManager
    ) {
        PtyHelper.setWindowSize(ptyFd, 80, 24)

        val pid = PtyHelper.forkAndExec(
            masterFd    = ptyFd,
            execPath    = command[0],
            args        = command,
            env         = env,
            cwd         = manager.homeDir.absolutePath
        )

        if (pid <= 0) {
            Log.e(TAG, "forkAndExec failed, switching to pipe")
            PtyHelper.closeFd(ptyFd)
            startWithPipe(command, env)
            return
        }

        masterFd = ptyFd
        childPid = pid
        useFallback = false
        Log.i(TAG, "Started PTY session: pid=$pid, masterFd=$masterFd")

        // Thread pembaca output
        readThread = Thread {
            val buf = ByteArray(4096)
            try {
                while (true) {
                    val n = PtyHelper.readFd(masterFd, buf, buf.size)
                    if (n <= 0) break
                    onOutput?.invoke(buf.copyOf(n))
                }
            } catch (e: Exception) {
                Log.d(TAG, "Read thread ended: ${e.message}")
            }
            val exitCode = PtyHelper.waitForProcess(childPid)
            Log.i(TAG, "Shell exited with code: $exitCode")
            onExit?.invoke(exitCode)
        }.also {
            it.name = "pty-reader"
            it.isDaemon = true
            it.start()
        }
    }

    // -------------------------------------------------------
    // Pipe Fallback Mode (basic, tanpa PTY)
    // -------------------------------------------------------

    private fun startWithPipe(command: Array<String>, env: Array<String>) {
        useFallback = true
        try {
            val envMap = env.associate {
                val i = it.indexOf('=')
                if (i < 0) it to "" else it.substring(0, i) to it.substring(i + 1)
            }

            val pb = ProcessBuilder(*command).apply {
                environment().putAll(envMap)
                redirectErrorStream(true)
            }
            val process = pb.start()
            fallbackProcess = process
            fallbackOutput = process.outputStream

            // Welcome message di pipe mode
            onOutput?.invoke("\u001b[33m[Mode Pipe - PTY tidak tersedia]\u001b[0m\r\n".toByteArray())

            readThread = Thread {
                try {
                    val buf = ByteArray(4096)
                    var n: Int
                    while (process.inputStream.read(buf).also { n = it } != -1) {
                        onOutput?.invoke(buf.copyOf(n))
                    }
                } catch (e: IOException) {
                    Log.d(TAG, "Pipe read ended: ${e.message}")
                }
                val exitCode = try { process.waitFor() } catch (e: Exception) { 0 }
                onExit?.invoke(exitCode)
            }.also {
                it.name = "pipe-reader"
                it.isDaemon = true
                it.start()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start process", e)
            onOutput?.invoke("Error: ${e.message}\r\n".toByteArray())
        }
    }

    // -------------------------------------------------------
    // Input / Control
    // -------------------------------------------------------

    /**
     * Kirim input ke shell (dari keyboard user)
     */
    fun write(data: ByteArray) {
        if (data.isEmpty()) return
        try {
            if (useFallback) {
                fallbackOutput?.write(data)
                fallbackOutput?.flush()
            } else if (masterFd > 0) {
                PtyHelper.writeFd(masterFd, data, data.size)
            }
        } catch (e: IOException) {
            Log.e(TAG, "Write failed: ${e.message}")
        }
    }

    fun write(text: String) = write(text.toByteArray(Charsets.UTF_8))

    /**
     * Update ukuran terminal saat WebView di-resize
     */
    fun resize(cols: Int, rows: Int) {
        if (!useFallback && masterFd > 0) {
            PtyHelper.setWindowSize(masterFd, cols, rows)
        }
    }

    /**
     * Hentikan sesi terminal
     */
    fun kill() {
        Log.i(TAG, "Killing session")
        if (useFallback) {
            fallbackProcess?.destroy()
        } else {
            if (childPid > 0) PtyHelper.killProcess(childPid)
            if (masterFd > 0) PtyHelper.closeFd(masterFd)
        }
        childPid = -1
        masterFd = -1
        fallbackProcess = null
        fallbackOutput = null
        readThread?.interrupt()
        readThread = null
    }
}
