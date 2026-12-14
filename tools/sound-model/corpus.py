"""Generate evaluation windows and a short arrangement from a verified CC0 kit."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import zipfile

import numpy as np
from scipy.io import wavfile
from scipy.signal import resample_poly

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("kit", type=Path)
parser.add_argument("output", type=Path)
args = parser.parse_args()
kit = args.kit.read_bytes()
digest = hashlib.sha256(kit).hexdigest()
holdout = digest == "f27eea5295e25bd9ae0bd5895b71514902cd0ba6294f6066951614380705253d"
if not holdout and digest != "6f2c91582c3697235ccf8538e744cbaff0a0a4c0b1ab4d005294f03d04af7af9":
    raise ValueError("Unexpected kit archive")
out = args.output
out.mkdir(exist_ok=True, parents=True)
rng = np.random.default_rng(20261215 if holdout else 20261214)
rate = 16000
size = 15600
items = {}
sounds = {}


def add(name, audio, label, scenario):
    data = np.asarray(audio, dtype="<f4")
    if len(data) != size or name in items:
        raise ValueError(name)
    data = data / max(float(abs(data).max()), 1e-8)
    file = out / (name + ".f32")
    file.write_bytes(data.tobytes())
    items[name] = dict(label=label, scenario=scenario, sha256=hashlib.sha256(file.read_bytes()).hexdigest())


def mix(track, sample, seconds, gain=1):
    start = round(seconds * rate)
    if start < len(track):
        count = min(len(track) - start, len(sample))
        track[start:start+count] += gain * sample[:count]


with zipfile.ZipFile(io.BytesIO(kit)) as z:
    for name in sorted(z.namelist()):
        if not name.endswith(".wav"):
            continue
        key = Path(name).stem.split(" - ")[-1].lower().replace(" (", "_").replace(")", "").replace(" ", "_")
        sr, a = wavfile.read(io.BytesIO(z.read(name)))
        if sr != 48000 or a.dtype != np.int32:
            raise ValueError(name)
        a = resample_poly(a.astype(float).mean(1) / 2**31, 1, 3)
        sounds[key] = a
        expected = ("KICK" if key.startswith("kick") else "HIHAT" if "hat_" in key
                    else "SNARE" if key.startswith(("snare", "rimshot"))
                    else "CYMBAL" if key.startswith(("ride", "crash", "china", "sizzle", "stack"))
                    else "UNSPECIFIED")
        for count in (1, 4):
            track = np.zeros(size)
            for i in range(count):
                mix(track, a, .042 + i * .225, 1 if i % 2 == 0 else .7)
            scenario = "single" if count == 1 else "repeat"
            add(key + "_" + scenario, track, expected, scenario)

t = np.arange(size) / rate
add("silence", t * 0, "UNKNOWN", "control")
add("noise", rng.normal(size=size), "UNSPECIFIED", "control")
add("tone", np.sin(2 * np.pi * 440 * t), "UNSPECIFIED", "control")
add("snap", rng.normal(size=size) * np.exp(-t / .012), "UNSPECIFIED", "control")
add("sweep", np.sin(2 * np.pi * (55 * t + 2 * (1 - np.exp(-70 * t)))) * np.exp(-10*t), "UNSPECIFIED", "control")
beat_length = .6 if holdout else .5
song = np.zeros(round(rate * beat_length * 16))
for beat in range(16):
    offset = .07 + beat * beat_length
    kick = "kick_open_medium" if holdout else "kick_hard"
    snare = "rimshot_hard" if holdout else "snare_medium"
    mix(song, sounds[kick if beat % 2 == 0 else snare], offset)
    mix(song, sounds["loose_hat_hard" if holdout else "closed_hat_medium"], offset + beat_length / 2, .6)
    if beat % 4 == 2:
        mix(song, sounds["kick_soft"], offset+.375, .75)
    if beat % 4 == 3:
        mix(song, sounds["tom_14_medium" if holdout else "mid_tom_medium"], offset+.275)
    if beat >= 8:
        freq = [110, 130.81, 146.83, 98][beat % 4]
        mix(song, .11 * np.sin(2 * np.pi * freq * t) * np.exp(-4*t), offset)
        mix(song, sounds["ride_soft" if holdout else "open_hat_soft"], offset, .55)
song += .002 * rng.normal(size=song.size)
song /= abs(song).max()
for i in range(8):
    add(f"groove_{i}", song[i*rate:i*rate+size], "UNSPECIFIED", "mixed")
wavfile.write(out / "groove.wav", rate, np.round(song * 30000).astype("<i2"))
(out / "cases.json").write_text(json.dumps(items, indent=2) + "\n")
print(len(items), "windows", len(sounds), "recorded hits")
