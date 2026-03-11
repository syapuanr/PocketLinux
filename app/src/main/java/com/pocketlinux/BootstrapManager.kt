package com.pocketlinux

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Mengelola path instalasi, URL download, dan command proot.
 * Mendukung Alpine, Debian, dan Ubuntu.
 */
class BootstrapManager(private val context: Context) {

    // === Direktori ===
    val filesDir: File get() = context.filesDir
    val rootfsDir: File get() = File(filesDir, "rootfs")
    val binDir: File get() = File(filesDir, "usr/bin")
    val homeDir: File get() = File(filesDir, "home/user")
    val prootBin: File get() = File(binDir, "proot")
    val tmpDir: File get() = File(filesDir, "tmp")

    private val prefs = context.getSharedPreferences("pocketlinux", Context.MODE_PRIVATE)

    var selectedDistro: Distro
        get() = Distro.valueOf(prefs.getString("distro", Distro.ALPINE.name)!!)
        set(value) = prefs.edit().putString("distro", value.name).apply()

    // -------------------------------------------------------
    // Distro definitions
    // -------------------------------------------------------

    enum class Distro(
        val displayName: String,
        val version: String,
        val description: String,
        val packageManager: String,
        val installCmd: String,
        val updateCmd: String,
        val approxSizeMB: Int,
        val emoji: String,
        val defaultShell: String
    ) {
        ALPINE(
            displayName    = "Alpine Linux",
            version        = "3.19",
            description    = "Super ringan, cepat, cocok untuk scripting",
            packageManager = "apk",
            installCmd     = "apk add",
            updateCmd      = "apk update && apk upgrade",
            approxSizeMB   = 6,
            emoji          = "\uD83C\uDFD4\uFE0F",
            defaultShell   = "/bin/sh"
        ),
        DEBIAN(
            displayName    = "Debian",
            version        = "12 Bookworm",
            description    = "Stabil, kompatibel luas, server-grade",
            packageManager = "apt",
            installCmd     = "apt install",
            updateCmd      = "apt update && apt upgrade",
            approxSizeMB   = 90,
            emoji          = "\uD83C\uDF00",
            defaultShell   = "/bin/bash"
        ),
        UBUNTU(
            displayName    = "Ubuntu",
            version        = "22.04 LTS",
            description    = "Paling familiar, ekosistem terlengkap",
            packageManager = "apt",
            installCmd     = "apt install",
            updateCmd      = "apt update && apt upgrade",
            approxSizeMB   = 80,
            emoji          = "\uD83D\uDFE0",
            defaultShell   = "/bin/bash"
        )
    }

    // -------------------------------------------------------
    // Status
    // -------------------------------------------------------

    fun isInstalled(): Boolean {
        if (!prootBin.exists() || !prootBin.canExecute()) return false
        if (!rootfsDir.exists()) return false
        return when (selectedDistro) {
            Distro.ALPINE  -> File(rootfsDir, "etc/alpine-release").exists()
            Distro.DEBIAN  -> File(rootfsDir, "etc/debian_version").exists()
            Distro.UBUNTU  -> File(rootfsDir, "etc/lsb-release").exists()
        }
    }

    fun resetInstallation() {
        rootfsDir.deleteRecursively()
        binDir.deleteRecursively()
        tmpDir.deleteRecursively()
    }

    // -------------------------------------------------------
    // CPU Architecture
    // -------------------------------------------------------

    enum class Arch { ARM64, ARM32, X86_64, X86 }

    fun getArchitecture(): Arch {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        return when {
            abi.contains("x86_64") -> Arch.X86_64
            abi.contains("x86")    -> Arch.X86
            abi.contains("arm64")  -> Arch.ARM64
            else                   -> Arch.ARM32
        }
    }

    // -------------------------------------------------------
    // Download URLs
    // -------------------------------------------------------

    fun getProotDownloadUrl(): String {
        return when (getArchitecture()) {
            Arch.ARM64  -> "https://github.com/proot-me/proot/releases/download/v5.4.0/proot-v5.4.0-aarch64-static"
            Arch.X86_64 -> "https://github.com/proot-me/proot/releases/download/v5.4.0/proot-v5.4.0-x86_64-static"
            Arch.ARM32  -> "https://github.com/proot-me/proot/releases/download/v5.4.0/proot-v5.4.0-armv7l-static"
            Arch.X86    -> "https://github.com/proot-me/proot/releases/download/v5.4.0/proot-v5.4.0-x86_64-static"
        }
    }

    fun getRootfsDownloadUrl(): String = when (selectedDistro) {
        Distro.ALPINE  -> getAlpineUrl()
        Distro.DEBIAN  -> getDebianUrl()
        Distro.UBUNTU  -> getUbuntuUrl()
    }

    // Ekstensi file untuk tau cara ekstrak
    fun getRootfsFileExt(): String = when (selectedDistro) {
        Distro.ALPINE  -> "tar.gz"
        Distro.DEBIAN  -> "tar.xz"
        Distro.UBUNTU  -> "tar.xz"
    }

    private fun getAlpineUrl(): String {
        val arch = when (getArchitecture()) {
            Arch.ARM64  -> "aarch64"
            Arch.X86_64 -> "x86_64"
            Arch.ARM32  -> "armv7"
            Arch.X86    -> "x86"
        }
        return "https://dl-cdn.alpinelinux.org/alpine/v3.19/releases/$arch/alpine-minirootfs-3.19.0-$arch.tar.gz"
    }

    private fun getDebianUrl(): String {
        val arch = when (getArchitecture()) {
            Arch.ARM64  -> "arm64"
            Arch.X86_64 -> "amd64"
            Arch.ARM32  -> "armhf"
            Arch.X86    -> "i386"
        }
        return "https://github.com/debuerreotype/docker-debian-artifacts/raw/dist-$arch/bookworm/slim/rootfs.tar.xz"
    }

    private fun getUbuntuUrl(): String {
        val arch = when (getArchitecture()) {
            Arch.ARM64  -> "arm64"
            Arch.X86_64 -> "amd64"
            Arch.ARM32  -> "armhf"
            Arch.X86    -> "i386"
        }
        return "https://cloud-images.ubuntu.com/minimal/releases/jammy/release/ubuntu-22.04-minimal-cloudimg-$arch-root.tar.xz"
    }

    // -------------------------------------------------------
    // proot command builder
    // -------------------------------------------------------

    fun buildProotCommand(shell: String? = null): Array<String> {
        val actualShell = shell ?: selectedDistro.defaultShell
        return arrayOf(
            prootBin.absolutePath,
            "--rootfs=${rootfsDir.absolutePath}",
            "--bind=/dev",
            "--bind=/proc",
            "--bind=/sys",
            "--bind=${homeDir.absolutePath}:/root",
            "--bind=${tmpDir.absolutePath}:/tmp",
            "-0",
            "--pwd=/root",
            actualShell, "-l"
        )
    }

    fun buildEnvironment(): Array<String> {
        val distroSpecific = when (selectedDistro) {
            Distro.ALPINE -> "MUSL_LOCPATH=/usr/share/i18n/locales/musl"
            Distro.DEBIAN,
            Distro.UBUNTU -> "DEBIAN_FRONTEND=noninteractive"
        }
        return arrayOf(
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "HOME=/root",
            "USER=root",
            "LOGNAME=root",
            "LANG=C.UTF-8",
            "LC_ALL=C.UTF-8",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "SHELL=${selectedDistro.defaultShell}",
            "PROOT_NO_SECCOMP=1",
            "PROOT_TMP_DIR=${tmpDir.absolutePath}",
            distroSpecific
        )
    }

    // -------------------------------------------------------
    // Post-install config per distro
    // -------------------------------------------------------

    fun getMotd(): String = when (selectedDistro) {
        Distro.ALPINE -> "\n  Alpine Linux ${selectedDistro.version} | proot | PocketLinux\n  $ apk add python3 git bash vim curl\n"
        Distro.DEBIAN -> "\n  Debian ${selectedDistro.version} | proot | PocketLinux\n  $ apt update && apt install python3 git vim curl\n"
        Distro.UBUNTU -> "\n  Ubuntu ${selectedDistro.version} | proot | PocketLinux\n  $ apt update && apt install python3 git vim curl\n"
    }

    fun getShellProfile(): String = when (selectedDistro) {
        Distro.ALPINE -> """
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export TERM=xterm-256color
export HOME=/root
alias ll='ls -la --color=auto'
PS1='\[\e[1;32m\]root@PocketLinux\[\e[0m\]:\[\e[1;34m\]\w\[\e[0m\]# '
""".trimIndent()
        Distro.DEBIAN,
        Distro.UBUNTU -> """
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export TERM=xterm-256color
export HOME=/root
alias ll='ls -la --color=auto'
alias la='ls -A --color=auto'
PS1='\[\e[1;32m\]root@PocketLinux\[\e[0m\]:\[\e[1;34m\]\w\[\e[0m\]\$ '
""".trimIndent()
    }
}
