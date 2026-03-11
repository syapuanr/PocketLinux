package com.pocketlinux

/**
 * Interface ke native library untuk manajemen PTY.
 * Semua fungsi di sini dipanggil via JNI dari pty_helper.c
 */
object PtyHelper {

    init {
        System.loadLibrary("pocketlinux-pty")
    }

    /**
     * Buat master PTY baru.
     * @return file descriptor master PTY, atau -1 jika gagal
     */
    external fun createPty(): Int

    /**
     * Dapatkan nama device slave PTY (e.g. "/dev/pts/3")
     */
    external fun getPtsName(masterFd: Int): String?

    /**
     * Set ukuran window terminal
     */
    external fun setWindowSize(fd: Int, cols: Int, rows: Int)

    /**
     * Fork child process dan exec proot dengan PTY.
     * @return PID child process, atau -1 jika gagal
     */
    external fun forkAndExec(
        masterFd: Int,
        execPath: String,
        args: Array<String>,
        env: Array<String>,
        cwd: String
    ): Int

    /**
     * Baca data dari fd (blocking)
     * @return jumlah byte yang dibaca, atau -1 jika error/EOF
     */
    external fun readFd(fd: Int, buf: ByteArray, maxLen: Int): Int

    /**
     * Tulis data ke fd
     * @return jumlah byte yang ditulis
     */
    external fun writeFd(fd: Int, buf: ByteArray, len: Int): Int

    /**
     * Tutup file descriptor
     */
    external fun closeFd(fd: Int)

    /**
     * Kirim SIGKILL ke process
     */
    external fun killProcess(pid: Int)

    /**
     * Cek apakah process masih berjalan
     */
    external fun isProcessAlive(pid: Int): Boolean

    /**
     * Tunggu process selesai dan return exit code
     */
    external fun waitForProcess(pid: Int): Int
}
