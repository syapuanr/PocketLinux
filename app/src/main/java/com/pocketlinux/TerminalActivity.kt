package com.pocketlinux

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * Activity utama — tampilan terminal berbasis xterm.js di WebView.
 *
 * Arsitektur komunikasi:
 * ┌─────────────────────────────────────────────────┐
 * │  WebView (xterm.js)                             │
 * │    ↓ onData(input)  → Android.sendInput()       │
 * │    ↑ term.write()   ← evaluateJavascript()      │
 * └─────────────────────────────────────────────────┘
 *           ↕
 * ┌─────────────────────────────────────────────────┐
 * │  TerminalSession                                │
 * │    ↕ write(data) / onOutput callback            │
 * └─────────────────────────────────────────────────┘
 *           ↕
 * ┌─────────────────────────────────────────────────┐
 * │  proot + Alpine Linux (via PTY/pipe)            │
 * └─────────────────────────────────────────────────┘
 */
class TerminalActivity : AppCompatActivity() {

    private val TAG = "PocketLinux-Terminal"

    private lateinit var webView: WebView
    private lateinit var session: TerminalSession
    private var isTerminalReady = false
    private val pendingOutput = mutableListOf<ByteArray>()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_terminal)

        // Layar tetap nyala selama terminal aktif
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        webView = findViewById(R.id.webView)
        session = TerminalSession(this)

        setupWebView()
        setupSession()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            setSupportZoom(false)
            builtInZoomControls = false
        }

        // JavaScript interface yang bisa dipanggil dari xterm.js
        webView.addJavascriptInterface(TerminalBridge(), "Android")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                Log.d(TAG, "WebView loaded: $url")
                // terminal.html akan memanggil Android.onReady() setelah init
            }
        }

        // Load terminal.html dari assets
        webView.loadUrl("file:///android_asset/terminal.html")
    }

    private fun setupSession() {
        session.onOutput = { data ->
            runOnUiThread {
                if (isTerminalReady) {
                    sendBytesToTerminal(data)
                } else {
                    // Buffer output sampai WebView siap
                    pendingOutput.add(data)
                }
            }
        }

        session.onExit = { code ->
            runOnUiThread {
                val msg = "\r\n\u001b[33m[Process exited dengan kode $code]\u001b[0m\r\n"
                sendBytesToTerminal(msg.toByteArray())
                Log.i(TAG, "Session exited: $code")
            }
        }
    }

    /**
     * Kirim bytes ke xterm.js menggunakan base64 encoding
     * (aman untuk semua karakter termasuk escape sequences ANSI)
     */
    private fun sendBytesToTerminal(data: ByteArray) {
        val b64 = Base64.encodeToString(data, Base64.NO_WRAP)
        webView.evaluateJavascript("termWriteBase64('$b64')", null)
    }

    // -------------------------------------------------------
    // JavaScript Interface
    // -------------------------------------------------------

    inner class TerminalBridge {

        /** Dipanggil xterm.js saat user ketik sesuatu */
        @JavascriptInterface
        fun sendInput(data: String) {
            session.write(data.toByteArray(Charsets.UTF_8))
        }

        /** Dipanggil xterm.js setelah terminal siap */
        @JavascriptInterface
        fun onReady() {
            runOnUiThread {
                Log.i(TAG, "Terminal ready, starting session")
                isTerminalReady = true

                // Flush output yang menunggu
                for (chunk in pendingOutput) {
                    sendBytesToTerminal(chunk)
                }
                pendingOutput.clear()

                // Mulai shell session
                session.start()
            }
        }

        /** Dipanggil xterm.js saat ukuran terminal berubah */
        @JavascriptInterface
        fun onResize(cols: Int, rows: Int) {
            Log.d(TAG, "Terminal resize: ${cols}x${rows}")
            session.resize(cols, rows)
        }

        /** Dipanggil untuk minta ulang instalasi */
        @JavascriptInterface
        fun reinstall() {
            runOnUiThread {
                showReinstallDialog()
            }
        }
    }

    // -------------------------------------------------------
    // Menu & Keyboard
    // -------------------------------------------------------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Session Baru").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(0, 2, 0, "Uninstall Alpine").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            1 -> { restartSession(); true }
            2 -> { showReinstallDialog(); true }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Ctrl+C → kirim SIGINT
        if (keyCode == KeyEvent.KEYCODE_C && event.isCtrlPressed) {
            session.write(byteArrayOf(3)) // ETX
            return true
        }
        // Ctrl+D → EOF
        if (keyCode == KeyEvent.KEYCODE_D && event.isCtrlPressed) {
            session.write(byteArrayOf(4)) // EOT
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun restartSession() {
        session.kill()
        isTerminalReady = false
        pendingOutput.clear()

        // Reset dan load ulang WebView
        webView.loadUrl("file:///android_asset/terminal.html")
        session = TerminalSession(this)
        setupSession()
    }

    private fun showReinstallDialog() {
        AlertDialog.Builder(this)
            .setTitle("Uninstall Alpine Linux?")
            .setMessage("Semua data di /root akan TERHAPUS. App akan membuka setup ulang.")
            .setPositiveButton("Ya, Hapus") { _, _ ->
                session.kill()
                BootstrapManager(this).resetInstallation()
                startActivity(Intent(this, SetupActivity::class.java))
                finish()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // -------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------

    override fun onDestroy() {
        super.onDestroy()
        // Session tetap berjalan jika ada background service
        // Untuk sekarang, kill saat activity destroy
        if (!isChangingConfigurations) {
            session.kill()
        }
    }
}
