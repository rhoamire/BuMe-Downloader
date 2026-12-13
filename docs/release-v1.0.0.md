Initial public release of **BuMe Downloader (Bulk Media Downloader)**.

### Included

- X/Twitter photos and videos, with original photo requests and explicit image sizes.
- Instagram posts/carousels and Reels, including FFmpeg audio/video merging.
- YouTube and TikTok video downloads: Best available, up to 1080p, or up to 720p.
- YouTube Audio: standalone M4A/WebM audio without conversion.
- Persistent queue, progress, pause/restart, retry, repeat downloads, history, and selectable destination.
- Separate encrypted Instagram, YouTube, and TikTok cookie imports.
- Light, dark, and system themes with the BuMe logo and updated social icons.

### Install

Download **BuMe-Downloader-v1.0.0-debug.apk** below, open it on Android, and allow installation from your browser/file manager when prompted. Android 8.0+, arm64-v8a or x86_64. This is a **debug-signed build**, not a Play Store/production-signed release. Its size reflects bundled Python and FFmpeg runtimes. `SHA256SUMS.txt` contains the APK hash.

### Cookies

Open **Settings → Connected sessions**, select the service, and import a Netscape `cookies.txt` export. YouTube Audio shares YouTube cookies. The [cookie guide](https://github.com/rhoamire/BuMe-Downloader/blob/main/docs/cookies.md) includes desktop browser extensions, direct Android export with Firefox, and the desktop yt-dlp export command. Cookie files are credentials: keep them private and remove unencrypted exports after import.

### Validation and limits

Debug build, 6 Kotlin tests, and 25 Python bridge tests pass. Live device checks saved Instagram, X, YouTube, TikTok, and YouTube audio; the user verified quality choices. Website changes/authentication can still break links. Some YouTube verification challenges and segmented streams are unsupported. The Android Firefox cookie export workflow and real YouTube/TikTok authenticated imports have not been verified end to end. Read the [README](https://github.com/rhoamire/BuMe-Downloader#known-limitations) and [third-party notices](https://github.com/rhoamire/BuMe-Downloader/blob/main/THIRD_PARTY_NOTICES.md) before using or redistributing the app.
