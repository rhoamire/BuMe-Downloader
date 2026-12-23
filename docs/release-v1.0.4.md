**Install this update manually if you have 1.0.3 or earlier.** Download **BuMe-Downloader-v1.0.4-debug.apk** from Assets, open it on Android and choose **Update** to keep your queue and history. The signing certificate matches the previous GitHub release. The APK supports Android 8.0+ on arm64-v8a and x86_64.

### What's new

- **In-app updates.** BuMe checks GitHub for stable releases when you open the app, once a day after a successful check. Use **Settings → App updates** to check manually or turn off automatic checks. You choose when to download. BuMe checks the APK's SHA-256, package name, version and signing certificate before you confirm installation in Android.
- **Cancel a post.** Expand a queued, active or paused post in Recent downloads or Queue and tap **Cancel**. Files already saved stay in History. Other posts continue in order. If extraction or merging has started, that step may finish before the queue advances.
- **Home header.** The BuMe Downloader title and theme switch sit above the Media and Audio tabs. Look for the update icon beside the title when a newer release is available.

### Verification

24 Kotlin tests, 35 Python tests and 3 Android device tests passed. The phone downloaded and verified the public 1.0.3 APK and rejected it as a downgrade. Installing a newer version through the updater still needs an end-to-end test.

This build is debug-signed. See **SHA256SUMS.txt** in Assets for the APK checksum and the [README](https://github.com/rhoamire/BuMe-Downloader/blob/v1.0.4/README.md#known-limitations) for current limitations.
