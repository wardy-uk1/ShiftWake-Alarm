"""Generates app/src/main/res/raw/shiftwake_alarm.ogg: ~2 s of alternating 880/660 Hz beeps (last-resort alarm tone)."""
import math, struct, subprocess, sys, wave, tempfile, os

RATE = 44100
out = sys.argv[1] if len(sys.argv) > 1 else "app/src/main/res/raw/shiftwake_alarm.ogg"
frames = bytearray()
for freq in (880, 660, 880, 660):
    n = int(RATE * 0.35)
    for i in range(n):
        env = min(1.0, i / 800, (n - i) / 800)  # short fade to avoid clicks
        frames += struct.pack("<h", int(32767 * 0.8 * env * math.sin(2 * math.pi * freq * i / RATE)))
    frames += b"\x00\x00" * int(RATE * 0.15)
with tempfile.TemporaryDirectory() as d:
    wav = os.path.join(d, "t.wav")
    with wave.open(wav, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE); w.writeframes(bytes(frames))
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", wav, "-c:a", "libvorbis", "-q:a", "3", out], check=True)
