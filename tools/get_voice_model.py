"""Fetch the two files the app needs to follow a voice into models/phone-assets/models/ (about 44 MB, not in git).

usage: python tools/get_voice_model.py

voice.bin  Mongolian speech model: bayartsogt/whisper-tiny-mn-9 (Apache-2.0), converted for whisper.cpp
vad.bin    Silero voice activity detector v6.2.0 (MIT)
Both are checked against a known SHA-256, so a damaged or swapped download is refused.
"""
import hashlib
import os
import sys
import urllib.request

REPO = "Kizaialt/daguul"
FILES = {
    "voice.bin": (f"https://github.com/{REPO}/releases/download/voice-model-1/voice.bin",
                  "0768944487f1e5fa4d02b9ffda773b38bfc2703ec91d936d7ff6d8afeb8dc409"),
    "vad.bin": ("https://huggingface.co/ggml-org/whisper-vad/resolve/main/ggml-silero-v6.2.0.bin",
                "2aa269b785eeb53a82983a20501ddf7c1d9c48e33ab63a41391ac6c9f7fb6987"),
}
TO = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "models", "phone-assets", "models")


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def main():
    os.makedirs(TO, exist_ok=True)
    for name, (url, expected) in FILES.items():
        path = os.path.join(TO, name)
        if os.path.exists(path) and sha256(path) == expected:
            print(f"{name}: already here")
            continue
        print(f"{name}: downloading {url}")
        part = path + ".part"
        try:
            urllib.request.urlretrieve(url, part)
        except OSError as e:
            sys.exit(f"{name}: the download failed ({e}). Check the connection and try again.")
        if sha256(part) != expected:
            os.remove(part)
            sys.exit(f"{name}: the downloaded file is not the expected one, so it was deleted.")
        os.replace(part, path)
        print(f"{name}: ok")


if __name__ == "__main__":
    main()
