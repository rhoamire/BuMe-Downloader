"""Keep date-only values distinct from timestamps and never substitute download time."""
from datetime import datetime, timezone


def _published(raw, day):
    try:
        if isinstance(raw, datetime):
            instant = raw if raw.tzinfo else raw.replace(tzinfo=timezone.utc)
        elif raw and float(raw) > 0:
            instant = datetime.fromtimestamp(float(raw), timezone.utc)
        else:
            instant = None
        if instant and instant.year >= 2000:
            return instant.astimezone(timezone.utc).isoformat(timespec="seconds")
    except (TypeError, ValueError, OSError, OverflowError):
        pass
    if isinstance(day, str) and len(day) == 8 and day.isdigit():
        try:
            return datetime.strptime(day, "%Y%m%d").date().isoformat()
        except ValueError:
            pass
    return None


def post_details(data, platform):
    if platform == "instagram":
        user = data.get("user") or data.get("owner") or {}
        handle = user.get("username") if isinstance(user, dict) else None
        name = user.get("full_name") if isinstance(user, dict) else None
        timestamp = data.get("taken_at") or data.get("taken_at_timestamp")
    elif platform == "x":
        user = data.get("author") or data.get("user") or {}
        handle = user.get("name") if isinstance(user, dict) else None
        name = user.get("nick") if isinstance(user, dict) else None
        timestamp = data.get("date")
    else:
        handle = None
        name = data.get("channel") or data.get("uploader") or data.get("creator")
        timestamp = data.get("timestamp")
    author = "@" + handle.strip().lstrip("@") if isinstance(handle, str) and handle.strip() else name
    values = {"author": author.strip()[:150] if isinstance(author, str) else None,
              "published": _published(timestamp, data.get("upload_date"))}
    return {key: value for key, value in values.items() if value}
