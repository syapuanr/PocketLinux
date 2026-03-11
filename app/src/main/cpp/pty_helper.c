/**
 * PocketLinux - pty_helper.c
 *
 * Native code untuk membuat dan mengelola Pseudo-Terminal (PTY).
 * PTY diperlukan agar shell berjalan secara interaktif (warna, vim, dll).
 *
 * Tanpa PTY, shell berjalan dalam mode "pipe" yang terbatas.
 */

#include <jni.h>
#include <android/log.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <errno.h>
#include <signal.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <sys/stat.h>
#include <termios.h>

#define TAG "PocketLinux-Native"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

// ============================================================
// PTY Management
// ============================================================

/**
 * Membuat master PTY. Return fd master, atau -1 jika gagal.
 */
JNIEXPORT jint JNICALL
Java_com_pocketlinux_PtyHelper_createPty(JNIEnv *env, jclass cls) {
    int master = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (master < 0) {
        LOGE("posix_openpt failed: %s", strerror(errno));
        return -1;
    }
    if (grantpt(master) < 0) {
        LOGE("grantpt failed: %s", strerror(errno));
        close(master);
        return -1;
    }
    if (unlockpt(master) < 0) {
        LOGE("unlockpt failed: %s", strerror(errno));
        close(master);
        return -1;
    }
    LOGI("PTY master created: fd=%d", master);
    return master;
}

/**
 * Mendapatkan nama slave device PTY (e.g. "/dev/pts/3")
 */
JNIEXPORT jstring JNICALL
Java_com_pocketlinux_PtyHelper_getPtsName(JNIEnv *env, jclass cls, jint masterFd) {
    char buf[256];
    if (ptsname_r(masterFd, buf, sizeof(buf)) != 0) {
        LOGE("ptsname_r failed: %s", strerror(errno));
        return NULL;
    }
    return (*env)->NewStringUTF(env, buf);
}

/**
 * Set ukuran terminal (kolom x baris) - penting agar display tidak rusak
 */
JNIEXPORT void JNICALL
Java_com_pocketlinux_PtyHelper_setWindowSize(JNIEnv *env, jclass cls,
                                              jint fd, jint cols, jint rows) {
    struct winsize ws = {
        (unsigned short)rows,
        (unsigned short)cols,
        0, 0
    };
    if (ioctl(fd, TIOCSWINSZ, &ws) < 0) {
        LOGE("TIOCSWINSZ failed: %s", strerror(errno));
    }
}

// ============================================================
// Fork & Exec
// ============================================================

/**
 * Fork process anak dan exec proot dengan slave PTY sebagai controlling terminal.
 * Return PID child, atau -1 jika gagal.
 */
JNIEXPORT jint JNICALL
Java_com_pocketlinux_PtyHelper_forkAndExec(
    JNIEnv *env, jclass cls,
    jint masterFd,
    jstring execPathJ,
    jobjectArray argsJ,
    jobjectArray envJ,
    jstring cwdJ)
{
    const char *execPath = (*env)->GetStringUTFChars(env, execPathJ, NULL);
    const char *cwd = (*env)->GetStringUTFChars(env, cwdJ, NULL);

    int argCount = (*env)->GetArrayLength(env, argsJ);
    int envCount = (*env)->GetArrayLength(env, envJ);

    char **argv = (char**)malloc((argCount + 1) * sizeof(char*));
    char **envp = (char**)malloc((envCount + 1) * sizeof(char*));

    for (int i = 0; i < argCount; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, argsJ, i);
        argv[i] = (char*)(*env)->GetStringUTFChars(env, s, NULL);
    }
    argv[argCount] = NULL;

    for (int i = 0; i < envCount; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, envJ, i);
        envp[i] = (char*)(*env)->GetStringUTFChars(env, s, NULL);
    }
    envp[envCount] = NULL;

    // Dapatkan slave PTY path
    char slaveName[256];
    if (ptsname_r(masterFd, slaveName, sizeof(slaveName)) != 0) {
        LOGE("ptsname_r failed: %s", strerror(errno));
        free(argv); free(envp);
        return -1;
    }

    LOGI("Forking: exec=%s, slave=%s", execPath, slaveName);

    pid_t pid = fork();

    if (pid < 0) {
        LOGE("fork failed: %s", strerror(errno));
        free(argv); free(envp);
        return -1;
    }

    if (pid == 0) {
        // === CHILD PROCESS ===

        // Buat session baru (terlepas dari terminal parent)
        if (setsid() < 0) {
            LOGE("setsid failed: %s", strerror(errno));
            _exit(1);
        }

        // Buka slave PTY
        int slaveFd = open(slaveName, O_RDWR);
        if (slaveFd < 0) {
            LOGE("open slave failed: %s", strerror(errno));
            _exit(1);
        }

        // Set sebagai controlling terminal
        if (ioctl(slaveFd, TIOCSCTTY, 0) < 0) {
            LOGE("TIOCSCTTY failed: %s (non-fatal)", strerror(errno));
            // Non-fatal di beberapa device Android
        }

        // Redirect stdin/stdout/stderr ke slave PTY
        dup2(slaveFd, STDIN_FILENO);
        dup2(slaveFd, STDOUT_FILENO);
        dup2(slaveFd, STDERR_FILENO);
        if (slaveFd > 2) close(slaveFd);

        // Tutup master (child tidak perlu master)
        close(masterFd);

        // Pindah ke working directory
        if (cwd && strlen(cwd) > 0) {
            mkdir(cwd, 0700);
            chdir(cwd);
        }

        // Exec proot!
        execve(execPath, argv, envp);

        // Kalau sampai sini, exec gagal
        LOGE("execve failed: %s", strerror(errno));
        _exit(127);
    }

    // === PARENT PROCESS ===
    LOGI("Child PID: %d", pid);
    free(argv); free(envp);
    (*env)->ReleaseStringUTFChars(env, execPathJ, execPath);
    (*env)->ReleaseStringUTFChars(env, cwdJ, cwd);
    return pid;
}

// ============================================================
// I/O Helpers
// ============================================================

/**
 * Baca data dari fd (master PTY). Non-blocking.
 */
JNIEXPORT jint JNICALL
Java_com_pocketlinux_PtyHelper_readFd(JNIEnv *env, jclass cls,
                                       jint fd, jbyteArray buf, jint maxLen) {
    jbyte *bytes = (*env)->GetByteArrayElements(env, buf, NULL);
    int n = (int)read(fd, bytes, (size_t)maxLen);
    (*env)->ReleaseByteArrayElements(env, buf, bytes, 0);
    return n;
}

/**
 * Tulis data ke fd (master PTY = input ke shell)
 */
JNIEXPORT jint JNICALL
Java_com_pocketlinux_PtyHelper_writeFd(JNIEnv *env, jclass cls,
                                        jint fd, jbyteArray buf, jint len) {
    jbyte *bytes = (*env)->GetByteArrayElements(env, buf, NULL);
    int n = (int)write(fd, bytes, (size_t)len);
    (*env)->ReleaseByteArrayElements(env, buf, bytes, JNI_ABORT);
    return n;
}

/**
 * Tutup file descriptor
 */
JNIEXPORT void JNICALL
Java_com_pocketlinux_PtyHelper_closeFd(JNIEnv *env, jclass cls, jint fd) {
    close(fd);
}

// ============================================================
// Process Management
// ============================================================

/**
 * Kirim SIGKILL ke proses
 */
JNIEXPORT void JNICALL
Java_com_pocketlinux_PtyHelper_killProcess(JNIEnv *env, jclass cls, jint pid) {
    if (pid > 0) {
        kill((pid_t)pid, SIGKILL);
    }
}

/**
 * Cek apakah proses masih berjalan
 */
JNIEXPORT jboolean JNICALL
Java_com_pocketlinux_PtyHelper_isProcessAlive(JNIEnv *env, jclass cls, jint pid) {
    if (pid <= 0) return JNI_FALSE;
    int status;
    pid_t result = waitpid((pid_t)pid, &status, WNOHANG);
    if (result == 0) return JNI_TRUE;  // masih berjalan
    return JNI_FALSE;
}

/**
 * Tunggu proses selesai dan return exit code
 */
JNIEXPORT jint JNICALL
Java_com_pocketlinux_PtyHelper_waitForProcess(JNIEnv *env, jclass cls, jint pid) {
    if (pid <= 0) return -1;
    int status;
    waitpid((pid_t)pid, &status, 0);
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return -1;
}
