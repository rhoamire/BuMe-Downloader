"""Publish the authorized BuMe release using Git Credential Manager in memory.

Credentials are never written to this repository, passed on a command line,
or printed. This uses the user's existing GitHub sign-in.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import urllib.error
import urllib.request

REPO = "rhoamire/BuMe-Downloader"
ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check-auth", action="store_true")
    parser.add_argument("--publish", action="store_true")
    args = parser.parse_args()
    env = dict(os.environ, GIT_TERMINAL_PROMPT="0", GCM_INTERACTIVE="Never")
    result = subprocess.run(["git", "credential", "fill"], input="protocol=https\nhost=github.com\nusername=rhoamire\n\n", text=True, capture_output=True, env=env, timeout=45)
    values = dict(line.split("=", 1) for line in result.stdout.splitlines() if "=" in line)
    token = values.get("password")
    if result.returncode or not token:
        raise SystemExit("No usable cached GitHub credential. Authenticate Git Credential Manager before publishing.")

    def request(path, data=None, method=None, content_type="application/json"):
        url = path if path.startswith("https://") else "https://api.github.com" + path
        headers = {"Authorization": "Bearer " + token, "Accept": "application/vnd.github+json", "User-Agent": "BuMe-Release", "X-GitHub-Api-Version": "2022-11-28"}
        if data is not None:
            headers["Content-Type"] = content_type
        if isinstance(data, dict):
            data = json.dumps(data).encode()
        try:
            with urllib.request.urlopen(urllib.request.Request(url, data=data, headers=headers, method=method), timeout=180) as response:
                return json.load(response)
        except urllib.error.HTTPError as error:
            # Do not print request headers or signed URLs.
            raise RuntimeError(f"GitHub API returned HTTP {error.code} for authorized release operation") from None

    user = request("/user")
    if user.get("login", "").lower() != "rhoamire":
        raise SystemExit("Saved GitHub credential does not match the authorized account.")
    print("Authenticated GitHub account: rhoamire", flush=True)
    if args.check_auth or not args.publish:
        return
    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    apk = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
    artifact_dir = ROOT / "release"
    artifact_dir.mkdir(exist_ok=True)
    asset = artifact_dir / "BuMe-Downloader-v1.0.0-debug.apk"
    asset.write_bytes(apk.read_bytes())
    digest = hashlib.sha256(asset.read_bytes()).hexdigest()
    checksums = artifact_dir / "SHA256SUMS.txt"
    checksums.write_text(f"{digest}  {asset.name}\n", encoding="utf-8")
    notes = (ROOT / "docs/release-v1.0.0.md").read_text(encoding="utf-8")
    release = request(f"/repos/{REPO}/releases", {"tag_name": "v1.0.0", "target_commitish": commit, "name": "BuMe Downloader v1.0.0", "body": notes, "draft": True, "prerelease": False}, "POST")
    print("Created draft release", release["html_url"], flush=True)
    for file in (asset, checksums):
        kind = "application/vnd.android.package-archive" if file.suffix == ".apk" else "text/plain"
        uploaded = request(f"https://uploads.github.com/repos/{REPO}/releases/{release['id']}/assets?name={file.name}", file.read_bytes(), "POST", kind)
        if uploaded.get("size") != file.stat().st_size:
            raise RuntimeError("Uploaded asset size did not match local file; draft left unpublished")
        print("Uploaded", uploaded["name"], uploaded["size"], flush=True)
    published = request(f"/repos/{REPO}/releases/{release['id']}", {"draft": False}, "PATCH")
    print("Published:", published["html_url"], flush=True)
    print("APK SHA-256:", digest, flush=True)


if __name__ == "__main__":
    main()
