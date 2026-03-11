# 🐧 PocketLinux

**Full Linux terminal emulator untuk Android** — tanpa root, menggunakan proot + Alpine Linux.

---

## Fitur

- ✅ Terminal interaktif dengan xterm.js (warna, emoji, semua karakter Unicode)
- ✅ Alpine Linux 3.19, Debian 12, atau Ubuntu 22.04 LTS (pilih saat setup)
- ✅ PTY mode (pseudo-terminal) — vim, nano, htop bisa jalan dengan benar
- ✅ Fallback pipe mode jika PTY tidak didukung device
- ✅ Tidak butuh root
- ✅ Tombol shortcut: Ctrl+C, Ctrl+D, Tab, Arrow keys
- ✅ Target: ARM64, ARMv7, x86_64

---

## Cara Build

### Kebutuhan
- **Android Studio Hedgehog** (2023.1.1) atau lebih baru
- **Android SDK** 34
- **Android NDK** 25.1.8937393
- **JDK** 17
- Koneksi internet (untuk download dependensi Gradle pertama kali)

### Langkah

1. **Buka project di Android Studio:**
   ```
   File → Open → pilih folder PocketLinux
   ```

2. **Install NDK** (kalau belum):
   ```
   SDK Manager → SDK Tools → NDK (Side by side) → Install
   ```

3. **Build APK:**
   ```
   Build → Build Bundle(s) / APK(s) → Build APK(s)
   ```
   APK ada di: `app/build/outputs/apk/debug/app-debug.apk`

4. **Install ke HP:**
   - Aktifkan "Install dari sumber tidak dikenal" di Settings → Security
   - Copy APK ke HP dan install

---

## Cara Pakai

1. Buka app → otomatis download Alpine Linux (~6MB) saat pertama kali
2. Tunggu instalasi selesai (~1-2 menit tergantung internet)
3. Terminal langsung terbuka!

### Perintah dasar Alpine Linux:
```sh
# Update package index
apk update

# Install python
apk add python3

# Install git
apk add git

# Install bash (Alpine default-nya ash)
apk add bash

# Install nano
apk add nano

# Install curl, wget
apk add curl wget
```

### Tips penggunaan:
- **Ctrl+C** → Stop proses yang berjalan
- **Ctrl+D** → Logout / EOF
- **Tab** → Auto-complete
- **↑↓** → History perintah
- Data di `/root` tersimpan permanen

---

## Arsitektur

```
┌─────────────────────────────────────┐
│  Android App (Kotlin)               │
│                                     │
│  TerminalActivity                   │
│    ↕ JavaScript bridge              │
│  WebView (xterm.js)                 │
│                                     │
│  TerminalSession                    │
│    ↕ PTY (JNI/NDK) atau pipe        │
│  proot-static                       │
│    ↕ chroot-like container          │
│  Alpine Linux rootfs                │
└─────────────────────────────────────┘
```

### File penting:
| File | Fungsi |
|------|--------|
| `cpp/pty_helper.c` | Native PTY management (fork, exec, read/write) |
| `PtyHelper.kt` | Kotlin wrapper ke native code |
| `BootstrapManager.kt` | Manajemen path, URL download, command proot |
| `TerminalSession.kt` | Sesi terminal (PTY + fallback pipe) |
| `SetupActivity.kt` | Download & install Alpine + proot |
| `TerminalActivity.kt` | UI terminal dengan WebView |
| `assets/terminal.html` | xterm.js frontend |

---

## Known Limitations

1. **Internet diperlukan saat install** — Alpine didownload ~5MB
2. **xterm.js dari CDN** — butuh internet saat pertama kali load (bisa difix dengan bundle lokal)
3. **Beberapa device Samsung** mungkin blokir PTY via SELinux — app otomatis fallback ke pipe mode
4. **Programs GUI** (seperti X11) tidak bisa berjalan
5. **Performance** sedikit lebih lambat dari Termux karena overhead WebView

---

## Troubleshooting

**"proot: error: ptrace"** → Set `PROOT_NO_SECCOMP=1` (sudah di-set otomatis)

**Terminal tidak muncul** → Cek koneksi internet, atau clear data app dan coba setup ulang

**Keyboard tidak muncul** → Tap pada area terminal

---

## License

MIT License — bebas dimodifikasi dan didistribusikan.

---

*Dibuat dengan ❤️ menggunakan Claude AI*
