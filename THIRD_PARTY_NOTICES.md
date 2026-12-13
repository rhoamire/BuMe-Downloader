# Third-party components

BuMe uses the following components. Their licenses and notices remain applicable; this document does not relicense them. Version pins are in `app/build.gradle.kts`, `build.gradle.kts`, and `gradle/wrapper/gradle-wrapper.properties`.

| Component | Version / license | Source and license |
| --- | --- | --- |
| gallery-dl | 1.32.22 · GPL-2.0-only | [Upstream source](https://codeberg.org/mikf/gallery-dl), [versioned PyPI source distribution](https://pypi.org/project/gallery-dl/1.32.22/#files), [included license](third_party/licenses/gallery-dl-LICENSE.txt) |
| yt-dlp | 2026.12.6 · Unlicense for original project code; additional notices apply to included third-party code | [Source](https://github.com/yt-dlp/yt-dlp/tree/2026.12.6), [included license](third_party/licenses/yt-dlp-LICENSE.txt) |
| FFmpegKit maintained / FFmpeg native bundle | `dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.7` · LGPL-3.0 per artifact metadata; transitive native codecs retain their own licenses | [Source, native build scripts, releases](https://github.com/ffmpegkit-maintained/ffmpeg), [license](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/LICENSE), [upstream third-party notices](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/THIRD-PARTY-NOTICES.txt) |
| smart-exception-java | 0.2.1 | [Source and license](https://github.com/arthenica/smart-exception-java) |
| Chaquopy | 17.2.0 | [Source and licenses](https://github.com/chaquo/chaquopy) |
| CPython runtime | 3.14 | [Source and Python license](https://www.python.org/downloads/source/), [license](https://docs.python.org/3/license.html) |
| AndroidX / Jetpack Compose / Material 3 / Room / WorkManager | Versions in Gradle files · principally Apache-2.0 | [AndroidX source](https://android.googlesource.com/platform/frameworks/support/), [Android licenses](https://source.android.com/docs/setup/about/licenses) |
| Kotlin | 2.2.21 · Apache-2.0 | [Source and license](https://github.com/JetBrains/kotlin/tree/v2.2.21) |
| OkHttp | 5.3.0 · Apache-2.0 | [Source](https://github.com/square/okhttp) |
| jsoup | 1.22.1 · MIT | [Source](https://github.com/jhy/jsoup) |
| Gradle wrapper | 9.6.0 · Apache-2.0 | [Source](https://github.com/gradle/gradle) |

Python networking dependencies installed alongside gallery-dl include Requests, urllib3, certifi, charset-normalizer, and idna. Their distribution metadata and licenses apply as well. See the pinned packages' source distributions for their full notices. This table is a guide to direct components, not a replacement for their complete license texts.

## Building or redistributing

The source tree provides BuMe's integration and build files. Dependency source/build locations are linked above, including gallery-dl's exact version and the maintained FFmpegKit project's native build scripts. The APK contains GPL/LGPL components: those terms continue to apply when copying or redistributing it. Do not remove upstream notices or assume that BuMe's own licensing choices override them. The dependency copies used by this build were not modified by this project.

## Artwork

The BuMe logo and color palette were supplied by the project owner. Social-media PNG marks were supplied by the project owner; the respective brands retain their trademark rights. Their inclusion does not imply endorsement. No independent artwork license is asserted here.
