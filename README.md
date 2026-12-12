# FFM File Manager

Memindahkan/menyalin file ke Android/data/com.dts.freefiremax/files/ lewat Storage Access Framework.
Tanpa root, Shizuku, atau ADB. Min SDK 30 (Android 11).

## Build APK debug
### Opsi A — Android Studio
1. Install Android Studio (Hedgehog atau lebih baru).
2. File > Open > pilih folder FFMFileManager. Setujui jika diminta Gradle (8.2) & Android SDK 34.
3. Tunggu sync selesai, lalu Build > Build Bundle(s)/APK(s) > Build APK(s).
4. Hasil: app/build/outputs/apk/debug/app-debug.apk
### Opsi B — GitHub Actions (tanpa PC)
1. Upload seluruh isi folder ini ke repo GitHub baru.
2. Tab Actions > Build APK > Run workflow.
3. Unduh artifact "ffm-debug-apk" (isinya app-debug.apk).
### Opsi C — Terminal
gradle assembleDebug   (perlu Gradle 8.2, JDK 17, Android SDK 34)

## Catatan
Android 11/MIUI 12.5 bisa memblokir Android/data di pemilih folder. Aplikasi menyediakan
panduan alternatif (salin ke folder lain, lalu pindahkan dengan File Manager MIUI).
