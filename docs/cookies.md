# Importing session cookies

Some public Instagram, YouTube, or TikTok links require a signed-in browser session. BuMe can import a **Mozilla/Netscape `cookies.txt` file** for each service. YouTube Audio shares the YouTube session. X cookie import is not currently implemented.

Cookies are account credentials. Keep exports private, never upload them to an issue or repository, and delete the unencrypted export after importing it. BuMe encrypts imported files with Android Keystore and removes its private temporary copy after extraction. **Forget this session** deletes the app's saved copy; signing out or revoking sessions on the website is how you invalidate the browser session itself.

## Import into BuMe

1. Export a cookie file using one of the methods below.
2. Open **BuMe → Settings → Connected sessions**.
3. Open the **Cookies** selector and choose **Instagram**, **YouTube**, or **TikTok**.
4. Tap **Import cookies.txt** (or **Replace cookies.txt**).
5. Select the downloaded file in Android's file picker. No storage-wide permission is needed.
6. Wait for the import confirmation, then submit the link again or retry its failed download.

Sessions are stored separately: importing YouTube cookies does not replace Instagram cookies. To remove one, select that service and tap **Forget this session**.

## Method 1: browser extension on a computer

1. Use your own browser profile and sign into the target website.
2. Install a cookie exporter from the browser's official add-on store. The [yt-dlp cookie FAQ](https://github.com/yt-dlp/yt-dlp/wiki/FAQ#how-do-i-pass-cookies-to-yt-dlp) names **Get cookies.txt LOCALLY** for Chrome and **cookies.txt** for Firefox. Review the extension's permissions and publisher before installing.
3. Open the website and use the extension to export in **Netscape / cookies.txt** format. Choose a current-site export when offered; JSON or a copied `Cookie:` header is not the right format. Export the full cookie set for the site, including its subdomains.
4. Transfer the file privately to your phone, for example with USB or Quick Share.
5. Follow **Import into BuMe** above, then remove the unencrypted export from your devices when it is no longer needed.

Do not confuse **Get cookies.txt LOCALLY** with the old **Get cookies.txt** extension; yt-dlp's FAQ warns that the latter was reported as malware and removed. An exporter may export cookies for every site, not just the current tab. Treat that file accordingly.

## Method 2: export directly on an Android phone

This method uses **Firefox for Android**, without a computer or root. Mozilla's [cookies.txt by Lennon Hill listing](https://addons.mozilla.org/en-US/firefox/addon/cookies-txt/) explicitly lists Android support and Netscape-format export. This export workflow is documented from Mozilla's listing; it has not been exercised end to end in this project's device tests.

1. Install Firefox for Android and open the official add-on listing above **in Firefox**.
2. Add the extension and review/grant its requested permissions. You can also find it through Firefox's **Extensions** menu; the menu name varies by version.
3. Visit `instagram.com`, `youtube.com`, or `tiktok.com` in that Firefox browser and sign in. Being signed into the separate social-media app or another browser does not sign Firefox in.
4. Open Firefox's menu → **Extensions → cookies.txt**, then export/download the cookie file. This extension describes its export as **all cookies**; the file can include other signed-in websites.
5. Find the exported `.txt` file in Downloads, then import it using BuMe's service selector as described above.
6. Remove the exported file after import. You can disable/remove the exporter if you no longer need it.

If Firefox does not save a file, check its Downloads list and the extension's permissions. Do not use a website that asks you to paste your cookie file. BuMe cannot directly read Chrome, Firefox, Instagram, or TikTok's private cookie databases because Android isolates apps; signing into a website within the browser and exporting is necessary. Installing a Chrome desktop extension in standard Chrome for Android is not this workflow.

## Method 3: yt-dlp on a computer, without an export extension

The [yt-dlp FAQ](https://github.com/yt-dlp/yt-dlp/wiki/FAQ#how-do-i-pass-cookies-to-yt-dlp) documents exporting directly from a desktop browser:

```sh
yt-dlp --cookies-from-browser firefox --cookies cookies.txt
```

You can substitute `chrome` where supported. Transfer that file to your phone and import it. Browser encryption/profile restrictions can prevent extraction; use the extension method if this fails. This command exports cookies for **all sites** in the selected profile. It is a desktop option, not a way for an unrooted Android app or Termux to read another app's private browser data.

## Requirements and troubleshooting

| Message or symptom | What to do |
| --- | --- |
| File rejected | Select a real Netscape `.txt` export, not JSON, HTML, an encrypted archive, or an HTTP header. Files must be at most 2 MB. A normal header starts with `# Netscape HTTP Cookie File` or `# HTTP Cookie File`. |
| Instagram session missing | Sign into Instagram in the exporting browser and export again. BuMe requires a nonempty Instagram `sessionid` cookie, including `#HttpOnly_` entries where applicable. |
| YouTube still asks for sign-in | Export a fresh YouTube browser session, replace the YouTube cookies, and retry. YouTube can rotate or revoke sessions and require additional verification. See [yt-dlp's YouTube cookie guidance](https://github.com/yt-dlp/yt-dlp/wiki/Extractors#exporting-youtube-cookies) for its private-window export procedure. Cookies alone do not solve every challenge; BuMe does not bundle yt-dlp's external JavaScript challenge runtime. |
| TikTok redirects to `/in/about` | The tested connection reached TikTok's India availability page. Check the intended network connection before retrying. Cookies cannot fix every regional or network restriction. |
| TikTok media returns HTTP 403 | Refresh the session export and retry on the same intended connection. Matching browser user-agent or other service checks may still be required; success is not guaranteed. |
| Browser is signed in but BuMe fails | Sessions can expire, and browser access does not guarantee extractor access. Read the error shown in BuMe's queue. Never post your cookie values when reporting a problem. |

Use exports from accounts and content you are authorized to access. Importing cookies does not add support for private posts or restricted content.

## Verification

BuMe's encrypted Instagram import was tested with a user-exported session. YouTube/TikTok cookie forwarding has automated test coverage, and live public downloads have succeeded, but real authenticated cookie imports for those two services were not verified. The phone-only Firefox steps are based on the extension's published Android/Netscape support, not a claim of hands-on testing.
