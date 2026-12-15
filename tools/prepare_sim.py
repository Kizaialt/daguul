"""Audio for the live simulator (android/eval, "live"): 16 kHz wav files and speech segments in runs/sim/.

usage: prepare_sim.py NAME=AUDIO ...          also writes NAME-far and NAME-mid, the same take as if the phone stood away
needs: ffmpeg, and pip install numpy soundfile faster-whisper
"""
import json
import os
import subprocess
import sys

import numpy as np
import soundfile as sf

from faster_whisper.vad import VadOptions, get_speech_timestamps

SR = 16000
OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "runs", "sim")


def load16k(path):
    r = subprocess.run(["ffmpeg", "-v", "error", "-i", path, "-f", "f32le", "-ac", "1", "-ar", str(SR), "-"],
                       capture_output=True, check=True)
    return np.frombuffer(r.stdout, np.float32).copy()


def away(x, echo, noise_db, seed=1):
    """A rough stand-in for distance: room echo plus fan-like noise, noise_db below the voice."""
    rng = np.random.default_rng(seed)
    t = np.arange(int(.35 * SR)) / SR
    ir = rng.standard_normal(len(t)) * np.exp(-t / .06) * echo
    ir[0] = 1
    ir[int(.012 * SR)] += echo * 2
    y = np.convolve(x, ir / np.sqrt((ir ** 2).sum()))[:len(x)]
    n = np.cumsum(rng.standard_normal(len(x)))
    n -= np.convolve(n, np.ones(400) / 400, "same")
    n = n / n.std() + .5 * rng.standard_normal(len(x))
    voice = np.sqrt((y[np.abs(y) > .02] ** 2).mean())
    y = y + n / n.std() * voice / 10 ** (noise_db / 20)
    return (y / np.abs(y).max() * .2).astype(np.float32)


def write(name, x):
    sf.write(os.path.join(OUT, f"{name}.wav"), x, SR, subtype="PCM_16")
    # must match VoiceEngine: START, STOP and QUIET_FRAMES
    segs = get_speech_timestamps(x, VadOptions(threshold=0.3, neg_threshold=0.15, min_silence_duration_ms=640, speech_pad_ms=0))
    with open(os.path.join(OUT, f"{name}.json"), "w") as f:
        json.dump([[round(s["start"] / SR, 3), round(s["end"] / SR, 3)] for s in segs], f)
    print(f"{name}: {len(x) / SR:.0f} s, {len(segs)} speech segments")


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    for pair in sys.argv[1:]:
        name, path = pair.split("=", 1)
        x = load16k(path)
        write(name, x)
        if not name.startswith("unrelated"):
            write(name + "-mid", away(x, .15, 18))
            write(name + "-far", away(x, .25, 10))
