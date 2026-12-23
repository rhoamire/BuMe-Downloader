### Changes since 1.0.0

- **Media** accepts mixed batches of X, Instagram, YouTube and TikTok links. **Audio** saves YouTube audio in its original format. Quality controls appear when relevant.
- **Instagram** now uses public links without a login. Photos, videos and silent clips in mixed carousels keep their slide numbers. Reels with separate video and audio tracks are merged on the device.
- **Background downloads** start from a persistent queue. Each post has a progress bar. Expand a row to see individual files, pause, resume or retry. On Android 13+, enable download notifications in Settings to follow progress outside BuMe.
- **Review, Queue and History** show the creator and original posting date when available. Timestamps use the device time zone. Earlier downloads keep their existing history.

### Install or update

Download **BuMe-Downloader-v1.0.3-debug.apk** from Assets and open it on Android 8.0+ (arm64-v8a or x86_64). This is a debug-signed APK. The package and signing certificate match the GitHub 1.0.0 release. Choose **Update** to retain your queue and history. The database upgrade is forward-only. The APK checksum is in **SHA256SUMS.txt**.

**Upgrading removes the Instagram session stored in BuMe.** It leaves your browser and exported files alone. Instagram may still restrict public links or require login. Only YouTube and TikTok support optional [cookie imports](https://github.com/rhoamire/BuMe-Downloader/blob/v1.0.3/docs/cookies.md).

### Verification

18 Kotlin and 35 Python tests passed. Galaxy S25 Ultra checks included a mixed eight-item Instagram carousel, a Reel with audio, background downloads, mixed-link quality controls and posting details in History.

See [known limitations](https://github.com/rhoamire/BuMe-Downloader/blob/v1.0.3/README.md#known-limitations) and [third-party notices](https://github.com/rhoamire/BuMe-Downloader/blob/v1.0.3/THIRD_PARTY_NOTICES.md).
