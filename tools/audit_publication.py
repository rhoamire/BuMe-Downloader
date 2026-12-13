"""Check the Git index for sensitive/generated files before publishing.

This is a focused safeguard, not a guarantee that arbitrary secrets are absent.
Only filenames are printed on findings, never matching credential values.
"""
from pathlib import PurePosixPath
import re
import subprocess

files = subprocess.check_output(["git", "ls-files", "-z"], text=True).split("\0")
patterns = [
    re.compile(rb"gh[pousr]_[A-Za-z0-9]{20,}"),
    re.compile(rb"github_pat_[A-Za-z0-9_]{30,}"),
    re.compile(rb"AKIA[0-9A-Z]{16}"),
    re.compile(rb"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----"),
    re.compile(rb"(?m)^#?HttpOnly_?[^\n]*\tTRUE\t[^\n]+\t(?:TRUE|FALSE)\t\d+\t[^\n]+\t[^\n]+$"),
]
findings = []
count = 0
for name in filter(None, files):
    path = PurePosixPath(name)
    if (set(path.parts) & {".gradle", ".kotlin", ".idea", ".download_diag", "__pycache__", ".venv", "build"}
            or path.name in {"local.properties", "PROJECT_CONTEXT.md", ".env"}
            or path.suffix.lower() in {".apk", ".aab", ".jks", ".keystore", ".p12", ".pem", ".db", ".sqlite", ".sqlite3", ".enc", ".pyc"}
            or ("cookies" in path.name.lower() and path.suffix.lower() == ".txt")):
        findings.append((name, "sensitive/generated filename"))
        continue
    data = subprocess.check_output(["git", "show", ":" + name])
    count += 1
    if b"\0" not in data and any(pattern.search(data) for pattern in patterns):
        findings.append((name, "potential credential content"))
if findings:
    for name, reason in findings:
        print(reason + ": " + name)
    raise SystemExit(1)
print(f"Reviewed {count} staged files: no excluded file types or targeted credential patterns found.")
