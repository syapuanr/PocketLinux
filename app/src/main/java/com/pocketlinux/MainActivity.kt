package com.pocketlinux

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity

/**
 * Activity pertama yang dibuka.
 * Cek apakah Alpine Linux sudah terinstall:
 * - Sudah → buka TerminalActivity langsung
 * - Belum → buka SetupActivity untuk download & install
 */
class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Layar penuh, hide status bar opsional
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val manager = BootstrapManager(this)

        val target = if (manager.isInstalled()) {
            Intent(this, TerminalActivity::class.java)
        } else {
            Intent(this, SetupActivity::class.java)
        }

        startActivity(target)
        finish()
    }
}
