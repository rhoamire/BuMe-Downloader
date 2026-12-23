"""Public Instagram media. Never open an account session or a persistent cookie jar."""

import json
from post_details import post_details
import re
from http.cookiejar import DefaultCookiePolicy
from urllib.parse import urlparse, urljoin, unquote

REFERER = {"Referer": "https://www.instagram.com/"}


class RejectCookies(DefaultCookiePolicy):
    def set_ok(self, cookie, request):
        return False

    def return_ok(self, cookie, request):
        return False


def _public_url(url):
    parsed = urlparse(url)
    hosts = ("instagram.com", "www.instagram.com", "m.instagram.com")
    if parsed.hostname in hosts and re.fullmatch(r"/share/(?:reel/|p/)?[A-Za-z0-9_-]+/?", parsed.path):
        import requests
        # Resolve the share token once. Never follow a redirect into a login or an external site.
        share = "https://www.instagram.com" + parsed.path
        with requests.Session() as session:
            session.trust_env = False
            session.cookies.set_policy(RejectCookies())
            with session.get(share, allow_redirects=False, timeout=15, stream=True) as response:
                response.raise_for_status()
                parsed = urlparse(urljoin(share, response.headers.get("Location", "")))
    match = re.fullmatch(r"/(?:[\w.]+/)?(p|reels?|tv)/([A-Za-z0-9_-]+)/?", parsed.path)
    if not match or parsed.hostname not in hosts:
        raise ValueError("Paste a direct public Instagram post or Reel link.")
    return f"https://www.instagram.com/{match[1]}/{match[2]}/"


def _read_post(url):
    from yt_dlp import YoutubeDL
    from yt_dlp.extractor.instagram import InstagramIE

    class PublicInstagram(InstagramIE):
        # Pinned yt-dlp's normal video processing drops photos and original dimensions.
        # Capture the ordered public product here, including single-photo posts.
        def _extract_product(self, product_info, video_id=None, get_comments=False):
            post = product_info[0] if isinstance(product_info, list) else product_info
            children = post.get("carousel_media")
            if children is None and post.get("media_type") != 8:
                children = [post]
            expected = post.get("carousel_media_count")
            if not children or (expected and int(expected) != len(children)):
                raise ValueError("Incomplete Instagram carousel")
            details = post_details(post, "instagram")
            entries = []
            for child in children:
                formats = []
                if child.get("video_versions") or child.get("video_dash_manifest"):
                    formats = self._extract_product_media(child)["formats"]
                entries.append({"product": child, "formats": formats, "details": details})
            return {"_type": "playlist", "id": video_id, "entries": entries}

    options = dict(quiet=True, no_warnings=True, cachedir=False, skip_download=True,
                   retries=0, extractor_retries=0, socket_timeout=20)
    with YoutubeDL(options, auto_init=False) as ydl:
        ydl.cookiejar.set_policy(RejectCookies())
        return PublicInstagram(ydl).extract(url)["entries"]


def _direct(item):
    return (item.get("url", "").startswith("https://") and not item.get("has_drm")
            and not item.get("fragments") and item.get("protocol") in (None, "https")
            and not urlparse(item["url"]).path.endswith((".m3u8", ".mpd")))


def _dimensions(item):
    return int(item.get("width") or 0), int(item.get("height") or 0)


def _photo(product, width, height):
    candidates = (product.get("image_versions2") or {}).get("candidates") or []
    eligible = []
    for candidate in candidates:
        if not _direct(candidate):
            continue
        w, h = _dimensions(candidate)
        if (width and w and w < width) or (height and h and h < height):
            continue
        # A logged-out response can omit dimensions on every rendition. Ignore
        # explicit square crops, keep source order on ties, and verify actual bytes in Android.
        if re.search(r"(?:^|[/_])s\d+x\d+(?:[/_]|$)", unquote(candidate["url"])):
            continue
        eligible.append(candidate)
    if not eligible:
        raise RuntimeError("Instagram did not provide a full-size photo. No preview was saved.")
    image = max(eligible, key=lambda c: _dimensions(c)[0] * _dimensions(c)[1]
                if all(_dimensions(c)) else width * height)
    ext = urlparse(image["url"]).path.rsplit(".", 1)[-1].lower()
    return dict(url=image["url"], extension=ext if ext in ("webp", "avif", "png") else "jpg",
                mediaType="IMAGE", width=width or _dimensions(image)[0],
                height=height or _dimensions(image)[1])


def _video(product, formats, width, height):
    direct = [f for f in formats if _direct(f)]
    audio = [f for f in direct if f.get("vcodec") == "none" and f.get("acodec") != "none"]
    best_audio = max(audio, key=lambda f: f.get("abr") or f.get("tbr") or 0, default=None)
    silent = product.get("has_audio") is False
    videos = [f for f in direct if f.get("vcodec") != "none"
              and (silent or f.get("acodec") != "none" or best_audio)]
    if not videos:
        raise RuntimeError("Instagram did not provide a playable video with its audio.")
    # Regular Instagram MP4s may omit both codec and size. Prefer a measured
    # full-size track over an unlabelled one, then verify the file before publishing.
    video = max(videos, key=lambda f: (_dimensions(f)[0] * _dimensions(f)[1], f.get("tbr") or 0))
    w, h = _dimensions(video)
    if (width and w and w < width) or (height and h and h < height):
        raise RuntimeError("Instagram only returned a lower-resolution video.")
    item = dict(url=video["url"], extension="mp4", mediaType="VIDEO",
                width=w or width, height=h or height, expectsAudio=not silent)
    if not silent and video.get("acodec") == "none":
        item.update(mediaType="VIDEO_MERGE", audioUrl=best_audio["url"], audioHeaders=REFERER)
    return item


def _resolve(entry):
    product = entry["product"]
    width = int(product.get("original_width") or 0)
    height = int(product.get("original_height") or 0)
    if product.get("media_type") == 2 or entry["formats"]:
        item = _video(product, entry["formats"], width, height)
    elif product.get("media_type") in (1, None) and product.get("image_versions2"):
        item = _photo(product, width, height)
    else:
        raise RuntimeError("Unsupported Instagram carousel item.")
    item.update(headers=REFERER, sourceId=str(product.get("pk") or ""))
    return item


def extract_instagram(url):
    try:
        public_url = _public_url(url)
        entries = _read_post(public_url)
    except Exception as exc:
        message = str(exc).lower()
        if any(word in message for word in ("429", "rate-limit", "too many", "challenge", "checkpoint")):
            raise RuntimeError("Instagram limited public access. Stop and try again later.") from None
        raise RuntimeError("Instagram could not load this public post. It may require login, be restricted or unavailable.") from None
    if not entries:
        raise RuntimeError("Instagram returned no public media.")
    result = []
    for index, entry in enumerate(entries, 1):
        try:
            item = _resolve(entry)
            item.update(entry.get("details", {}))
            item["postUrl"] = public_url
            result.append(item)
        except RuntimeError as error:
            raise RuntimeError(f"Item {index}: {error}") from None
    return json.dumps(result)
