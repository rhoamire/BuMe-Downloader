<p align="center"><img src="assets/brand/bume-logo-transparent.png" width="120" alt="BuMe logo"></p>

# BuMe Downloader

**Bulk Media Downloader** saves photos, videos and audio directly on Android. Paste a mix of links in **Media**, pick individual files with **Review**, or switch to **Audio** for YouTube tracks.

[Download v1.0.3 APK](https://github.com/rhoamire/BuMe-Downloader/releases/download/v1.0.3/BuMe-Downloader-v1.0.3-debug.apk) · [Release notes and checksums](https://github.com/rhoamire/BuMe-Downloader/releases/tag/v1.0.3) · [Cookie guide](docs/cookies.md) · [Known limitations](#known-limitations)

## What's new in 1.0.3

- **Two download modes** replace six source buttons. Paste links to see the relevant quality controls.
- **Public Instagram downloads work without cookies.** Mixed carousels keep photos and videos in slide order. Upgrading removes any Instagram session previously imported into BuMe.
- **Background downloads** continue when you leave the app. Each post has a compact progress row that expands to show its files.
- **Creator and posting time** appear in Review, Queue and History when available. Previously saved posts stay in your history without new lookups.

## Sources

| Source | Downloads |
| --- | --- |
| X / Twitter | Photos and videos from individual posts. Photos default to `name=orig`, with explicit size choices and no automatic size fallback. |
| Instagram | Public photos and mixed photo/video carousels. Each slide keeps its original number, including when you select a subset. |
| Instagram Reels | Public videos. Separate video and audio tracks are merged without re-encoding. Silent clips stay silent. |
| YouTube | Individual videos and Shorts, with audio. Best available, up to 1080p, or up to 720p. |
| TikTok | Individual videos, with the same quality choices. |
| YouTube Audio | Best available standalone audio, preserving its native M4A or WebM/Opus format. |

Downloads use one persistent queue with progress, pause/restart, retries, and history. Files go to **Downloads/BuMe Downloader** or a folder you choose. Photos, videos, and audio remain individual files; the app does not create ZIP archives. Completed links can be downloaded again with distinct filenames. Source URLs and content hashes remain in local history.

## Install

The debug-signed APK supports **Android 8.0+** on **arm64-v8a** and **x86_64** devices.

1. Download `BuMe-Downloader-v1.0.3-debug.apk` from the [release assets](https://github.com/rhoamire/BuMe-Downloader/releases/tag/v1.0.3). You can compare its SHA-256 with `SHA256SUMS.txt` on the same page.
2. Open the APK on your phone. If prompted, allow your browser or file manager to install apps.
3. Tap **Install** or **Update**, then open **BuMe Downloader**. For progress notifications on Android 13+, go to **Settings → Download notifications**.

**Upgrading from the GitHub 1.0.0 APK?** Install over your existing copy to keep your queue and history. Both APKs use the same signing certificate. The database upgrade is forward-only. Avoid reinstalling 1.0.0 over the upgraded database. Locally rebuilt APKs may use a different signature. Uninstalling clears the queue, history and imported sessions.

## Use

1. On **Collect**, choose **Media** for photos and videos or **Audio** for YouTube audio only.
2. Paste one link or several separated by spaces or newlines. Media detects X, Instagram posts and Reels, YouTube and TikTok in the same batch.
3. The relevant controls appear after pasting. Choose an X photo size or a YouTube/TikTok quality if desired. **Best available** is the default. A resolution cap uses the best source within the limit; it never upscales. Portrait quality uses the shorter edge.
4. Tap **Download all** or **Download audio** for bulk downloading, or **Review** for one post at a time. Review allows item selection and per-photo X size choices.
5. Check **Recent downloads** or **Queue**. Both show all posts with active jobs first. Tap a progress bar to expand file details, pause, resume or retry failed files. Each file contributes equally to the percentage. **History** lists saved files and can open them in another installed app.

Review, expanded queue entries and History show the creator and publication date when the source supplies them. Times use your device time zone. Date-only uploads retain their calendar date. The queued time is separate. Older downloads remain intact without fetching their metadata again.

You can also share a link to BuMe using Android's share sheet. Shared YouTube links use normal video downloading; select Audio and paste the link for audio-only output. YouTube playlist-only URLs are rejected; a video URL with an attached playlist downloads only the video.

**Download all** saves your batch before resolving media links. WorkManager processes it in the background. On Android 13 and later, you can allow progress notifications in Settings. Returning Home leaves downloads queued. Android may delay work when offline or when system limits apply. After a force stop, reopen BuMe to resume outstanding jobs. A file interrupted mid-transfer may restart.

**Settings** contains System/Light/Dark appearance, destination folder, video quality, X image size, and per-service cookie imports.

## Cookies and authentication

Instagram uses public access only. BuMe resolves direct post, Reel and supported share links on-device with yt-dlp. It keeps no Instagram login, uses no cookie file and stops the remaining Instagram links in a batch if extraction fails. On upgrade, the app removes its old Instagram session and key. This does not sign you out of Instagram or delete browser exports outside BuMe.

Public links can still request a signed-in browser session. Import your own **Netscape-format `cookies.txt`** through **Settings → Connected sessions → Cookies: [service] → Import cookies.txt**. This option is available only for YouTube and TikTok. YouTube Audio uses the YouTube session.

The [step-by-step cookie guide](docs/cookies.md) covers:

- Exporting with a desktop browser extension and transferring the file to your phone.
- Exporting directly on Android using Firefox and the Android-compatible `cookies.txt` extension.
- Exporting on a computer with yt-dlp's `--cookies-from-browser` command.
- File format requirements, service-specific errors, expired sessions, and removing saved cookies.

Never share cookie files, paste them into issues, or commit them to Git. They can grant access to your account. BuMe encrypts imports with Android Keystore; temporary files are removed after extraction. Android's sandbox prevents BuMe from directly reading another browser/app's private session database. See [yt-dlp's cookie FAQ](https://github.com/yt-dlp/yt-dlp/wiki/FAQ#how-do-i-pass-cookies-to-yt-dlp) and [Mozilla's Android-compatible add-on listing](https://addons.mozilla.org/en-US/firefox/addon/cookies-txt/) for the documented export methods.

## Build from source

The project uses Kotlin, Jetpack Compose/Material 3, Room, WorkManager, OkHttp, Android MediaStore/Storage Access Framework, and Chaquopy. gallery-dl and yt-dlp run inside embedded Python; the APK bundles an FFmpegKit runtime for local stream merging.

Requirements:

- Android SDK **37**, with its required build tools. Install it through Android Studio's SDK Manager.
- A JDK compatible with Gradle 9.6. The verified Windows build launches Gradle with **JDK 23**. `gradle/gradle-daemon-jvm.properties` requests **JDK 25** for the daemon and includes download locations. Java/Kotlin bytecode targets Java 17.
- Host **Python 3.14** for Chaquopy's build tools.
- Network access for Gradle, Maven, and Python dependencies.

Clone the repository, then configure your SDK using `ANDROID_HOME` or an untracked `local.properties`:

```properties
sdk.dir=/absolute/path/to/Android/Sdk
```

Build and run the Kotlin tests:

```sh
# macOS / Linux
chmod +x gradlew
./gradlew assembleDebug testDebugUnitTest
```

```powershell
# Windows
.\gradlew.bat assembleDebug testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Install it with Android's file manager or `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

Run the Python bridge tests using a disposable virtual environment:

```sh
python -m venv .venv
# Activate .venv for your shell, then:
python -m pip install gallery-dl==1.32.22 yt-dlp==2026.12.6
python -m unittest discover -s app/src/test/python -v
```

The application ID/Kotlin package remains `app.kpoparchive` for compatibility with existing installations; the product name is **BuMe Downloader**. Local SDK paths, cookies, keys, databases, build caches, and APKs are excluded from Git. APK downloads are provided through Releases.

## Known limitations

- Website changes, authentication checks, rate limits, and network restrictions can break individual links. Cookies do not guarantee access or add support for private posts.
- This build does not bundle yt-dlp's external JavaScript challenge runtime. Some YouTube links can require additional verification or fail despite cookies.
- Unsupported segmented streams are rejected; not every HLS/DASH combination can be downloaded by the native transfer worker.
- A quality cap uses an available source at or below the selected resolution. If none meets it, the app reports an error rather than exceeding the cap.
- Instagram can omit original upload dimensions. BuMe checks downloaded dimensions against available metadata and rejects known undersized files. Matching dimensions cannot prove byte-for-byte identity with the original upload. Public links can still be login-gated or rate limited. A post that cannot be resolved completely is reported as an error.
- Pause/retry refreshes video URLs and may restart the current transfer. This is not guaranteed byte-resume after every interruption.
- X cookie import is not implemented. Some X posts requiring authentication may fail.
- TikTok can redirect to its regional availability page or reject media requests. The app follows Android's active connection, including a connected system VPN; it has no built-in VPN/proxy controls.
- YouTube Audio preserves the source audio format. It does not convert to MP3.
- Cookies exported from a different browser user-agent or session can still be rejected by a service.

## Verification

- The debug APK builds successfully. **18 Kotlin unit tests** and **35 Python bridge tests** pass.
- On the Galaxy S25 Ultra, the Media form showed both quality menus for mixed X and YouTube links. Review displayed the creator and posting time for an eight-item Instagram carousel. A Reel saved through Android Share retained those details in History.
- Live device checks on a Galaxy S25 Ultra saved X media, five-image Instagram carousels, an FFmpeg-merged Reel, YouTube video, TikTok video, and YouTube M4A audio.
- The user verified the video-quality options on-device.
- Light/dark UI, updated copy/icons, and the corrected logo were inspected on-device.
- Cookie-free device checks saved a mixed eight-item carousel with a silent video in position five and a 1080 × 1920 Reel with stereo audio. The saved files were decoded with FFmpeg.
- YouTube/TikTok authenticated cookie imports and the phone-only Firefox export workflow have not been verified end to end in device tests.
- The build was verified on Windows. Other host operating systems have not been tested.

## Dependencies and artwork

See [third-party notices](THIRD_PARTY_NOTICES.md) for pinned dependencies, licenses, and source links. BuMe's logo and palette were supplied by the project owner; social-media marks belong to their respective owners. The corrected logo preserves the original artwork and makes only the outside of its rounded border transparent.

This repository does not currently grant a separate project-wide software license; publishing source does not change the licenses of bundled third-party components.
