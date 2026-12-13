"""Small Python bridge around gallery-dl and yt-dlp for the Android queue."""

import json
import os
from urllib.parse import parse_qs, urlencode, urlparse, urlunparse


def _normalise(url, extension, kind, headers=None, metadata=None, audio_url=None, audio_headers=None):
    item = {
        "url": url,
        "extension": extension.lower().lstrip("."),
        "mediaType": kind,
        "headers": headers or {},
        "width": int((metadata or {}).get("width") or 0),
        "height": int((metadata or {}).get("height") or 0),
        "originalWidth": int((metadata or {}).get("width_original") or 0),
        "originalHeight": int((metadata or {}).get("height_original") or 0),
    }
    if audio_url:
        item["audioUrl"] = audio_url
        item["audioHeaders"] = audio_headers or {}
    return item


def _url_records(records, url_message):
    """Yield only complete URL records; DataJob also stores 2-field messages."""
    for record in records:
        if not isinstance(record, (tuple, list)) or len(record) != 3:
            continue
        if record[0] == url_message:
            yield record[1], record[2]


def extract_instagram_post(url, cookie_file=None):
    """Resolve an Instagram post/carousel. DataJob preserves carousel item order."""
    from gallery_dl import config, job
    from gallery_dl.extractor.common import Message

    config.clear()
    config.set(("extractor", "instagram"), "videos", "merged")
    config.set(("extractor", "instagram"), "static-videos", False)
    if cookie_file and os.path.isfile(cookie_file):
        config.set(("extractor", "instagram"), "cookies", cookie_file)
    config.set(("cache",), "file", os.path.join(os.path.expanduser("~"), "gallery-dl-cache.sqlite"))
    result = job.DataJob(url)
    result.run()
    items = []
    for media_url, metadata in _url_records(result.data, Message.Url):
        if not isinstance(media_url, str) or not isinstance(metadata, dict):
            continue
        if not media_url.startswith(("https://", "http://")):
            continue

        video_url = metadata.get("video_url")
        kind = "VIDEO" if video_url and media_url == video_url else "IMAGE"
        extension = metadata.get("extension")
        if not extension:
            extension = os.path.splitext(urlparse(media_url).path)[1].lstrip(".")
        if not extension:
            extension = "mp4" if kind == "VIDEO" else "jpg"

        width = int(metadata.get("width") or 0)
        height = int(metadata.get("height") or 0)
        original_width = int(metadata.get("width_original") or 0)
        original_height = int(metadata.get("height_original") or 0)
        # Instagram can expose only a cropped/preview candidate. Refuse to enqueue it
        # when gallery-dl can tell that it is smaller than the post's original dimensions.
        if kind == "IMAGE" and original_width and original_height and (
            width < original_width or height < original_height
        ):
            raise RuntimeError(
                "Instagram exposed a lower-resolution image ({}x{}; original {}x{}). "
                "No preview was queued.".format(width, height, original_width, original_height)
            )

        headers = dict(metadata.get("_http_headers") or {})
        headers.setdefault("Referer", "https://www.instagram.com/")
        items.append(_normalise(media_url, extension, kind, headers, metadata))

    if not items:
        detail = str(result.exception).strip() if result.exception else ""
        if detail:
            raise RuntimeError("gallery-dl could not resolve this Instagram post: " + detail)
        raise RuntimeError(
            "gallery-dl could not resolve this Instagram post. It may be unavailable, "
            "login-gated, or Instagram may be requiring a session cookie."
        )
    return json.dumps(items)


def extract_x_post(url, photo_size="orig"):
    """Resolve ordered X photos and videos at the requested photo size."""
    from gallery_dl import config, job
    from gallery_dl.extractor.common import Message

    config.clear()
    supported_sizes = {"orig", "4096x4096", "large", "medium", "small"}
    if photo_size not in supported_sizes:
        raise ValueError("Unsupported X image size: " + str(photo_size))
    # A one-element size list disables gallery-dl's automatic size fallback.
    config.set(("extractor", "twitter"), "size", [photo_size])
    config.set(("extractor", "twitter"), "videos", True)
    config.set(("cache",), "file", os.path.join(os.path.expanduser("~"), "gallery-dl-cache.sqlite"))
    result = job.DataJob(url)
    result.run()

    items = []
    for media_url, metadata in _url_records(result.data, Message.Url):
        if not isinstance(media_url, str) or not isinstance(metadata, dict):
            continue
        if not media_url.startswith(("https://", "http://")):
            continue
        extension = (metadata.get("extension") or
                     os.path.splitext(urlparse(media_url).path)[1].lstrip(".") or "jpg")
        extension = extension.lower().lstrip(".")
        if extension not in ("jpg", "jpeg", "png", "webp", "avif", "mp4", "m4v", "mov", "webm"):
            continue
        kind = "VIDEO" if extension in ("mp4", "m4v", "mov", "webm") else "IMAGE"
        # Refuse any unexpected photo rendition instead of silently accepting another size.
        if kind == "IMAGE" and "name=" + photo_size not in media_url:
            raise RuntimeError("gallery-dl did not return the selected X image size; no other rendition was queued.")
        headers = dict(metadata.get("_http_headers") or {})
        headers.setdefault("Referer", "https://x.com/")
        items.append(_normalise(media_url, extension, kind, headers, metadata))

    if not items:
        detail = str(result.exception).strip() if result.exception else ""
        if detail:
            raise RuntimeError("gallery-dl could not resolve this X post: " + detail)
        raise RuntimeError(
            "gallery-dl found no photographs in this X post. It may be unavailable, "
            "login-gated, or contain unsupported media."
        )
    return json.dumps(items)


def extract_reel(url, cookie_file=None):
    """Resolve an Instagram Reel with the shared yt-dlp video path."""
    return _extract_video(url, cookie_file, "instagram", "Reel")


def extract_youtube_video(url, cookie_file=None, quality="best"):
    """Resolve one YouTube video (never a playlist) using yt-dlp."""
    return _extract_video(_normalise_youtube_url(url), cookie_file, "youtube", "YouTube video", quality)


def extract_youtube_audio(url, cookie_file=None, quality="best"):
    """Download the best standalone audio stream without lossy conversion."""
    return _extract_video(_normalise_youtube_url(url), cookie_file, "youtube", "YouTube audio", audio_only=True)


def _normalise_youtube_url(url):
    """Canonicalize youtu.be and mobile/music/embed hosts for yt-dlp."""
    parsed = urlparse(url)
    host = (parsed.hostname or "").lower()
    if host == "youtu.be":
        video_id = parsed.path.strip("/").split("/")[0]
        if not video_id:
            return url
        query = parse_qs(parsed.query, keep_blank_values=True)
        params = {"v": video_id}
        for key in ("list", "index", "t", "start"):
            if key in query:
                params[key] = query[key][-1]
        return urlunparse(("https", "www.youtube.com", "/watch", "", urlencode(params), ""))
    if host in ("m.youtube.com", "music.youtube.com", "youtube-nocookie.com", "www.youtube-nocookie.com"):
        return urlunparse(("https", "www.youtube.com", parsed.path, parsed.params, parsed.query, parsed.fragment))
    return url


def extract_tiktok_video(url, cookie_file=None, quality="best"):
    """Resolve one TikTok video using yt-dlp."""
    return _extract_video(url, cookie_file, "tiktok", "TikTok video", quality)


def _fits_quality(media, quality):
    if quality == "best":
        return True
    dimensions = [int(media.get(key) or 0) for key in ("width", "height")]
    known = [value for value in dimensions if value > 0]
    # Portrait 720p is typically 720x1280. Do not mistake it for >1080p.
    return bool(known) and min(known) <= int(quality)


def _transfer_headers(info, media, cookiejar=None, referer_host="youtube"):
    headers = dict(info.get("http_headers") or {})
    headers.update(media.get("http_headers") or {})
    headers.setdefault("Referer", "https://www." + referer_host + ".com/")
    if cookiejar is not None:
        cookie = cookiejar.get_cookie_header(media["url"])
        if cookie:
            headers["Cookie"] = cookie
    return headers


def _check_tiktok_formats(info, ydl, quality="best"):
    """Verify a small byte request with the extraction session before queueing."""
    from yt_dlp.networking import Request
    candidates = sorted((f for f in info.get("formats", [])
                         if f.get("url") and f.get("vcodec") not in (None, "none")
                         and f.get("acodec") not in (None, "none")
                         and not f.get("has_drm") and f.get("format_note") != "UNPLAYABLE"
                         and _fits_quality(f, quality)
                         and f.get("protocol") in (None, "http", "https")),
                        key=lambda f: (f.get("height") or 0, f.get("tbr") or 0), reverse=True)
    if not candidates:
        return
    for candidate in candidates[:12]:
        headers = _transfer_headers(info, candidate, getattr(ydl, "cookiejar", None), "tiktok")
        headers["Range"] = "bytes=0-0"
        try:
            with ydl.urlopen(Request(candidate["url"], headers=headers)) as response:
                if not response.read(1):
                    continue
        except Exception:
            continue
        candidate.pop("__needs_testing", None)
        info["formats"] = [candidate]
        info["requested_downloads"] = []
        return
    raise RuntimeError("TikTok rejected its video download URLs. Import fresh TikTok cookies in Settings and retry on the same connection. The service may still restrict this session or network.")


def _extract_video(url, cookie_file, referer_host, label, quality="best", audio_only=False):
    """Resolve one best available video and audio source for queue download."""
    if quality not in ("best", "720", "1080"):
        raise ValueError("Unsupported video quality: " + str(quality))
    parsed_url = urlparse(url)
    if referer_host == "youtube" and (
        parsed_url.path.rstrip("/").endswith("/playlist")
        or ("list" in parsed_url.query and "v" not in dict(part.split("=", 1) for part in parsed_url.query.split("&") if "=" in part))
    ):
        raise RuntimeError("Playlist links are not supported yet. Use a single YouTube video link.")

    from yt_dlp import YoutubeDL

    options = {
        "quiet": True,
        "no_warnings": True,
        "skip_download": True,
        "noplaylist": True,
        "cookiefile": cookie_file if cookie_file and os.path.isfile(cookie_file) else None,
        # Inspect all formats first. We select a complete, muxed stream below, or
        # report that FFmpeg is required when only separate/segmented streams exist.
        "cachedir": False,
    }
    with YoutubeDL(options) as ydl:
        try:
            info = ydl.extract_info(url, download=False)
        except Exception as error:
            message = str(error)
            if referer_host == "tiktok" and "/in/about" in message:
                raise RuntimeError("TikTok redirected this link to its India availability page. Check that the intended network connection is active, then retry.") from None
            if referer_host == "youtube" and any(term in message.lower() for term in ("sign in", "cookies", "confirm your age")):
                raise RuntimeError("YouTube requests a browser session for this video. In Settings select YouTube and import fresh cookies.txt, then retry. YouTube may still require additional verification.") from None
            raise
        cookiejar = getattr(ydl, "cookiejar", None)
        if referer_host == "tiktok" and info and not info.get("entries"):
            _check_tiktok_formats(info, ydl, quality)

    if not info:
        raise RuntimeError("yt-dlp returned no " + label + " media.")
    if info.get("entries"):
        entries = [entry for entry in info["entries"] if entry]
        if len(entries) != 1:
            raise RuntimeError("This link contains multiple videos. Submit a single video link instead of a playlist or collection.")
        info = entries[0]
    if not info:
        raise RuntimeError("yt-dlp returned no playable " + label + ".")

    all_formats = list(info.get("requested_downloads") or []) + list(info.get("formats") or [])
    def supported_format(item):
        return (
            isinstance(item, dict) and item.get("url")
            and not item.get("has_drm")
            and not item.get("__needs_testing")
            and item.get("format_note") != "UNPLAYABLE"
            and item.get("protocol") not in ("m3u8", "m3u8_native", "http_dash_segments")
        )

    if audio_only:
        audio_formats = [item for item in all_formats if supported_format(item)
                         and item.get("vcodec") == "none"
                         and item.get("acodec") not in (None, "none")]
        selected_audio = max(audio_formats, key=lambda item: (
            item.get("abr") or item.get("tbr") or 0, item.get("asr") or 0), default=None)
        if selected_audio is None:
            raise RuntimeError("YouTube did not provide a downloadable standalone audio stream. No video was queued.")
        extension = selected_audio.get("ext") or "m4a"
        if extension == "mp4":
            extension = "m4a"
        return json.dumps([_normalise(selected_audio["url"], extension, "AUDIO",
                                     _transfer_headers(info, selected_audio, cookiejar, referer_host), selected_audio)])

    complete = [
        item for item in all_formats
        if supported_format(item)
        and item.get("vcodec") not in (None, "none")
        and item.get("acodec") not in (None, "none")
        and _fits_quality(item, quality)
    ]
    selected = max(complete, key=lambda item: (item.get("height") or 0, item.get("tbr") or 0), default=None)
    video_only = [
        item for item in all_formats if supported_format(item)
        and item.get("vcodec") not in (None, "none") and item.get("acodec") in (None, "none")
        and _fits_quality(item, quality)
    ]
    audio_only = [
        item for item in all_formats if supported_format(item)
        and item.get("acodec") not in (None, "none") and item.get("vcodec") in (None, "none")
    ]
    video = max(video_only, key=lambda item: (item.get("height") or 0, item.get("tbr") or 0), default=None)
    audio = max(audio_only, key=lambda item: (item.get("abr") or 0, item.get("tbr") or 0), default=None)
    selected_score = (selected.get("height") or 0, selected.get("tbr") or 0) if selected else (-1, -1)
    split_score = (video.get("height") or 0, video.get("tbr") or 0) if video and audio else (-1, -1)

    if video and audio and split_score > selected_score:
        video_headers = _transfer_headers(info, video, cookiejar, referer_host)
        audio_headers = _transfer_headers(info, audio, cookiejar, referer_host)
        return json.dumps([_normalise(
            video["url"], "mp4", "VIDEO_MERGE", video_headers, video,
            audio_url=audio["url"], audio_headers=audio_headers,
        )])

    media_url = selected.get("url") if selected else None
    if not media_url:
        if quality != "best":
            raise RuntimeError("No downloadable video with audio is available at or below " + quality + "p. Try Best available. The app does not upscale or silently exceed your selected limit.")
        raise RuntimeError("yt-dlp did not provide a downloadable video and audio stream for this " + label + ".")

    protocol = selected.get("protocol") or ""
    if protocol in ("m3u8", "m3u8_native", "http_dash_segments") or ".m3u8" in media_url:
        raise RuntimeError(
            "This " + label + " is delivered as segmented media. The app cannot download this stream format yet."
        )

    headers = _transfer_headers(info, selected, cookiejar, referer_host)
    ext = selected.get("ext") or "mp4"
    return json.dumps([_normalise(media_url, ext, "VIDEO", headers, selected)])
