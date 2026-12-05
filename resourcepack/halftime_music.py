"""Original halftime show music, synthesised from scratch (nothing sampled or borrowed).

Every track is 120 BPM, one beat every half second, so the plugin's effects (a beat every 10 ticks) land with the music.
Each runs a little over a minute, the default halftime length.
"""
import numpy as np

BPM = 120
BEAT = 60 / BPM
BAR = 4 * BEAT


def hz(midi):
    return 440.0 * 2 ** ((midi - 69) / 12)


class Track:
    def __init__(self, rate, bars):
        self.rate = rate
        self.out = np.zeros(int(rate * (bars * BAR + 2)))

    def add(self, start, sig, gain=1.0):
        i = int(start * self.rate)
        end = min(len(self.out), i + len(sig))
        if i < end:
            self.out[i:end] += sig[: end - i] * gain

    def t(self, seconds):
        return np.arange(int(seconds * self.rate)) / self.rate

    # ------------------------------------------------------------ instruments

    def env(self, n, attack, release, sustain=1.0):
        e = np.ones(n) * sustain
        a, r = min(n, int(attack * self.rate)), min(n, int(release * self.rate))
        if a:
            e[:a] = np.linspace(0, 1, a) * np.maximum(sustain, 1)
        if r:
            e[n - r:] *= np.linspace(1, 0, r)
        return e

    def tone(self, start, beats, midi, kind="brass", gain=0.2):
        dur = beats * BEAT
        tt = self.t(dur + 0.08)
        f = hz(midi)
        if kind == "brass":
            vib = 1 + 0.004 * np.sin(2 * np.pi * 5.5 * tt) * np.minimum(1, tt / 0.25)
            ph = 2 * np.pi * f * np.cumsum(vib) / self.rate
            bright = np.minimum(1, tt / 0.06)
            sig = sum(np.sin(k * ph) / k ** (1.6 - 0.5 * bright) for k in range(1, 9))
            sig *= self.env(len(tt), 0.03, 0.08)
        elif kind == "tuba":
            ph = 2 * np.pi * f * tt
            sig = (np.sin(ph) + 0.5 * np.sin(2 * ph) + 0.25 * np.sin(3 * ph)) * self.env(len(tt), 0.02, 0.1)
        elif kind == "pluck":
            ph = 2 * np.pi * f * tt
            sig = sum(np.sin(k * ph) / k for k in range(1, 7)) * np.exp(-tt * 9)
        elif kind == "pad":
            sig = sum(np.sin(2 * np.pi * f * d * tt + d) for d in (0.995, 1.0, 1.005)) / 3
            sig += 0.3 * sum(np.sin(4 * np.pi * f * d * tt) for d in (0.997, 1.003)) / 2
            sig *= self.env(len(tt), 0.4, 0.4)
        elif kind == "lead":
            ph = 2 * np.pi * f * tt * (1 + 0.003 * np.sin(2 * np.pi * 6 * tt))
            sig = sum(np.sin(k * ph) / k for k in range(1, 12, 2)) * self.env(len(tt), 0.01, 0.06)
        elif kind == "bass":
            ph = 2 * np.pi * f * tt
            sig = (np.sin(ph) + 0.35 * np.sin(2 * ph)) * np.exp(-tt * 2.5) * self.env(len(tt), 0.005, 0.05)
        elif kind == "guitar":
            ph = 2 * np.pi * f * tt
            raw = np.sin(ph) + np.sin(ph * 1.5) + 0.6 * np.sin(ph * 2) + 0.3 * np.sin(ph * 3)
            sig = np.tanh(raw * 2.5) * np.exp(-tt * 3) * self.env(len(tt), 0.005, 0.05)
        else:
            raise ValueError(kind)
        self.add(start, sig, gain)

    def chord(self, start, beats, notes, kind, gain):
        for n in notes:
            self.tone(start, beats, n, kind, gain / len(notes) * 1.6)

    def kick(self, start, gain=0.9):
        tt = self.t(0.35)
        f = 45 + 90 * np.exp(-tt * 30)
        self.add(start, np.sin(2 * np.pi * np.cumsum(f) / self.rate) * np.exp(-tt * 9), gain)

    def snare(self, start, gain=0.45, rng=None):
        tt = self.t(0.22)
        noise = rng.uniform(-1, 1, len(tt))
        self.add(start, (noise * 0.8 + 0.5 * np.sin(2 * np.pi * 190 * tt)) * np.exp(-tt * 22), gain)

    def hat(self, start, gain=0.12, rng=None, open_=False):
        tt = self.t(0.25 if open_ else 0.05)
        n = rng.uniform(-1, 1, len(tt))
        n = np.diff(n, prepend=0)
        self.add(start, n * np.exp(-tt * (12 if open_ else 70)), gain)

    def crash(self, start, gain=0.25, rng=None):
        tt = self.t(1.6)
        n = np.diff(rng.uniform(-1, 1, len(tt)), prepend=0)
        self.add(start, n * np.exp(-tt * 2.2), gain)

    def done(self):
        x = self.out
        x = x / (np.max(np.abs(x)) + 1e-9) * 1.4
        x = np.tanh(x) * 0.92
        fade = int(1.5 * self.rate)
        x[-fade:] *= np.linspace(1, 0, fade)
        return x


# ---------------------------------------------------------------- the marching band: a fight song in B flat

def bands(rate):
    rng = np.random.default_rng(1)
    tr = Track(rate, 32)
    Bb, Eb, F = [58, 62, 65], [63, 67, 70], [65, 69, 72]
    prog = [Bb, Bb, Eb, Bb, F, F, Bb, Bb]
    # (beats, midi) per bar, 0 is a rest
    melody = [
        [(1, 70), (1, 74), (1, 77), (1, 82)],
        [(1.5, 81), (0.5, 79), (1, 77), (1, 74)],
        [(1, 75), (1, 79), (1, 82), (1, 79)],
        [(2, 77), (1, 74), (1, 70)],
        [(1, 72), (1, 77), (1, 81), (1, 77)],
        [(1.5, 79), (0.5, 77), (1, 75), (1, 72)],
        [(1, 74), (0.5, 77), (0.5, 79), (1, 81), (1, 84)],
        [(3, 82), (1, 0)],
    ]

    def cadence(bar, big):
        s = bar * BAR
        for b in range(4):
            tr.kick(s + b * BEAT, 0.7 if b % 2 == 0 else 0.35)
        for i in range(16):
            accent = i % 4 == 0
            if big or i % 2 == 0 or i in (13, 14, 15):
                tr.snare(s + i * BEAT / 4, 0.4 if accent else 0.18, rng)
        if bar % 8 == 0:
            tr.crash(s, 0.2, rng)

    def phrase(start_bar, octave=0, harmony=False):
        for i in range(8):
            s = (start_bar + i) * BAR
            root = prog[i][0] - 24
            # oom-pah: tuba on 1 and 3, chord stabs on 2 and 4
            tr.tone(s, 0.9, root, "tuba", 0.35)
            tr.tone(s + 2 * BEAT, 0.9, root + 7, "tuba", 0.3)
            for b in (1, 3):
                tr.chord(s + b * BEAT, 0.45, prog[i], "brass", 0.16)
            at = s
            for beats, n in melody[i]:
                if n:
                    tr.tone(at, beats * 0.95, n + octave, "brass", 0.24)
                    if harmony:
                        tr.tone(at, beats * 0.95, n + octave - (4 if n % 12 in (10, 3, 5) else 3), "brass", 0.13)
                at += beats * BEAT
            cadence(start_bar + i, False)

    for b in range(2):
        cadence(b, True)
    phrase(2)
    phrase(10, harmony=True)
    for b in (18, 19):
        cadence(b, True)
    phrase(20, octave=12, harmony=True)
    # big finish
    s = 28 * BAR
    for b in range(3):
        tr.chord(s + b * BEAT * 1.5, 1.2, [n + 12 for n in Bb], "brass", 0.4)
        tr.kick(s + b * BEAT * 1.5)
        tr.snare(s + b * BEAT * 1.5, 0.5, rng)
    tr.chord(s + 5 * BEAT, 6, [n + 12 for n in Bb] + [82], "brass", 0.5)
    tr.tone(s + 5 * BEAT, 6, 46, "tuba", 0.4)
    tr.crash(s + 5 * BEAT, 0.35, rng)
    tr.kick(s + 5 * BEAT)
    return tr.done()


# ---------------------------------------------------------------- the drones: synthwave in A minor

def drones(rate):
    rng = np.random.default_rng(2)
    tr = Track(rate, 32)
    chords = [[57, 60, 64], [53, 57, 60], [48, 52, 55], [55, 59, 62]]  # Am F C G
    lead = [76, 0, 74, 76, 79, 0, 76, 74, 72, 0, 72, 74, 76, 0, 74, 72,
            72, 0, 71, 72, 74, 0, 72, 71, 67, 0, 69, 71, 72, 74, 76, 79]
    for bar in range(30):
        s = bar * BAR
        ch = chords[bar % 4]
        intro, full = bar < 4, 8 <= bar < 26
        tr.chord(s, 4, [n + 12 for n in ch], "pad", 0.22 if intro else 0.16)
        if not intro:
            arp = [ch[0] + 12, ch[1] + 12, ch[2] + 12, ch[1] + 24]
            for i in range(16):
                tr.tone(s + i * BEAT / 4, 0.3, arp[i % 4], "pluck", 0.12)
            for i in range(8):
                tr.tone(s + i * BEAT / 2, 0.45, ch[0] - 12, "bass", 0.3)
        if bar >= 6:
            for b in range(4):
                tr.kick(s + b * BEAT, 0.8)
                tr.hat(s + b * BEAT + BEAT / 2, 0.1, rng, open_=True)
            tr.snare(s + BEAT, 0.3, rng)
            tr.snare(s + 3 * BEAT, 0.3, rng)
        if full and bar >= 12:
            for i in range(8):
                n = lead[((bar - 12) % 4) * 8 + i]
                if n:
                    tr.tone(s + i * BEAT / 2, 0.5, n, "lead", 0.14)
        if bar % 8 == 0 and bar:
            tr.crash(s, 0.18, rng)
    s = 30 * BAR
    tr.chord(s, 4, [69, 72, 76, 81], "pad", 0.3)
    tr.kick(s)
    tr.crash(s, 0.25, rng)
    return tr.done()


# ---------------------------------------------------------------- the concert: stadium rock in E

def concert(rate):
    rng = np.random.default_rng(3)
    tr = Track(rate, 32)
    roots = [52, 59, 61, 57]  # E B C#m A
    triads = [[64, 68, 71], [59, 63, 66], [61, 64, 68], [57, 61, 64]]
    hook = [(1, 76), (0.5, 76), (0.5, 78), (1, 80), (1, 78),
            (1, 75), (0.5, 75), (0.5, 76), (1, 78), (1, 75),
            (1, 73), (0.5, 73), (0.5, 75), (1, 76), (1, 80),
            (1.5, 78), (0.5, 76), (2, 76)]
    for bar in range(30):
        s = bar * BAR
        r = roots[bar % 4]
        intro, chorus = bar < 2, 10 <= bar < 18 or 22 <= bar < 30
        # drums
        if intro:
            for i in range(8):
                tr.snare(s + i * BEAT / 2, 0.15 + 0.04 * i + (0.2 if bar else 0), rng)
            tr.kick(s)
        else:
            tr.kick(s)
            tr.kick(s + 2 * BEAT)
            tr.kick(s + 2.5 * BEAT, 0.6)
            tr.snare(s + BEAT, 0.5, rng)
            tr.snare(s + 3 * BEAT, 0.5, rng)
            for i in range(8):
                tr.hat(s + i * BEAT / 2, 0.14 if i % 2 == 0 else 0.08, rng, open_=chorus and i == 7)
            if bar in (2, 10, 18, 22):
                tr.crash(s, 0.3, rng)
            # bass and chugging power chords
            for i in range(8):
                tr.tone(s + i * BEAT / 2, 0.45, r - 12, "bass", 0.32)
                tr.chord(s + i * BEAT / 2, 0.45, [r, r + 7, r + 12], "guitar", 0.14 if chorus else 0.09)
        if 18 <= bar < 22:
            tr.chord(s, 4, triads[bar % 4], "pad", 0.2)
        if chorus:
            at = s
            # the hook spans four bars
            start = ((bar - (10 if bar < 18 else 22)) % 4)
            beats_in = 0
            for beats, n in hook:
                if start * 4 <= beats_in < start * 4 + 4:
                    tr.tone(s + (beats_in - start * 4) * BEAT, beats * 0.95, n, "lead", 0.18)
                    tr.tone(s + (beats_in - start * 4) * BEAT, beats * 0.95, n - 12, "brass", 0.08)
                beats_in += beats
    s = 30 * BAR
    tr.chord(s, 5, [52, 59, 64, 68, 71], "guitar", 0.5)
    tr.tone(s, 5, 40, "bass", 0.4)
    tr.kick(s)
    tr.crash(s, 0.4, rng)
    return tr.done()


def tracks(rate):
    return {"bands": bands(rate), "drones": drones(rate), "concert": concert(rate)}


if __name__ == "__main__":
    import wave
    for name, x in tracks(44100).items():
        with wave.open(f"/tmp/halftime_{name}.wav", "wb") as f:
            f.setnchannels(1); f.setsampwidth(2); f.setframerate(44100)
            f.writeframes((np.clip(x, -1, 1) * 30000).astype("<i2").tobytes())
        print(name, len(x) / 44100)
