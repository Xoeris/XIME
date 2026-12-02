#!/usr/bin/env python3
"""What cross-building XIME's media library for Windows needs, downloaded into build/deps and checked by SHA-256:
llvm-mingw (the compiler, on a Linux x86_64 host) and FFmpeg's LGPL shared libraries for the target.

usage: fetch_windows_deps.py [win-x64] [win-arm64]      (default: win-x64)
"""
import hashlib
import pathlib
import shutil
import sys
import tarfile
import urllib.request
import zipfile

DEPS = pathlib.Path(__file__).resolve().parent.parent / "build" / "deps"
FFMPEG = "https://github.com/BtbN/FFmpeg-Builds/releases/download/autobuild-2026-10-31-12-59/ffmpeg-n8.1.3-27-g8dca1586f4-"
PACKAGES = {
    "llvm-mingw": (
        "https://github.com/mstorsjo/llvm-mingw/releases/download/20261117/llvm-mingw-20261117-ucrt-ubuntu-22.04-x86_64.tar.xz",
        "e7a15a49a2ea95e9f3d8a9d0cfabe5052a4b10fb4777cc54de5a8c27b64bb701",
    ),
    "ffmpeg-win-x64": (
        FFMPEG + "win64-lgpl-shared-8.1.zip",
        "5cef7bc48e513f3cee7c881e8b2999d835541edb1846c3e89443a67f8f8556ab",
    ),
    "ffmpeg-win-arm64": (
        FFMPEG + "winarm64-lgpl-shared-8.1.zip",
        "7cc09ffd85f4f74609564f157d037b202cf91f9d3a349ef42e3f72ee19277320",
    ),
}


def fetch(name):
    url, digest = PACKAGES[name]
    target = DEPS / name
    stamp = target / ".sha256"
    if stamp.is_file() and stamp.read_text() == digest:
        return
    DEPS.mkdir(parents=True, exist_ok=True)
    archive = DEPS / url.rsplit("/", 1)[1]
    print(f"XIME: downloading {archive.name}")
    urllib.request.urlretrieve(url, archive)
    with archive.open("rb") as data:
        found = hashlib.file_digest(data, "sha256").hexdigest()
    if found != digest:
        archive.unlink()
        sys.exit(f"{archive.name}: SHA-256 is {found}, expected {digest}")
    unpacked = DEPS / (name + ".new")
    shutil.rmtree(unpacked, ignore_errors=True)
    if archive.suffix == ".zip":
        with zipfile.ZipFile(archive) as z:
            z.extractall(unpacked)
    else:
        with tarfile.open(archive) as t:
            t.extractall(unpacked, filter="data")
    # Each archive holds one folder; that folder becomes `target`.
    (inner,) = unpacked.iterdir()
    shutil.rmtree(target, ignore_errors=True)
    inner.rename(target)
    unpacked.rmdir()
    stamp.write_text(digest)
    archive.unlink()


if __name__ == "__main__":
    targets = sys.argv[1:] or ["win-x64"]
    if unknown := [t for t in targets if "ffmpeg-" + t not in PACKAGES]:
        sys.exit(f"unknown target: {unknown}")
    if sys.platform == "linux":  # on Windows, Visual Studio compiles
        fetch("llvm-mingw")
    for t in targets:
        fetch("ffmpeg-" + t)
