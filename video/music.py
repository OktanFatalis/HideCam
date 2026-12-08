#!/usr/bin/env python3
"""Original royalty-free backing track for the HideCam demo: A-minor synth pop, 100 BPM."""
import numpy as np, wave, sys
SR = 48000; BPM = 100; BEAT = 60 / BPM; DUR = float(sys.argv[2]) if len(sys.argv) > 2 else 40.0
N = int(SR * DUR); L = np.zeros(N); R = np.zeros(N)
def f(n): return 440 * 2 ** ((n - 69) / 12)
prog = [[57, 60, 64], [53, 57, 60], [48, 52, 55], [55, 59, 62]]  # Am F C G
bar = 4 * BEAT
def add(sig, start, pan=0.0, gain=1.0):
    i = int(start * SR); j = min(N, i + len(sig))
    if i >= N: return
    s = sig[:j - i] * gain
    L[i:j] += s * (1 - pan) ; R[i:j] += s * (1 + pan)
def env(n, a, d):
    t = np.arange(n) / SR
    return np.minimum(1, t / max(a, 1e-4)) * np.exp(-t / d)
t_bar = np.arange(int(2 * bar * SR)) / SR
for k in range(int(DUR / (2 * bar)) + 1):
    ch = prog[k % 4]; st = k * 2 * bar
    # pad: detuned saws, slow attack, low-passed
    pad = np.zeros_like(t_bar)
    for n in ch:
        for det in (-0.12, 0.12):
            ph = (f(n - 12 + det) * t_bar) % 1.0
            pad += 2 * ph - 1
    a = np.minimum(1, t_bar / 0.6) * np.minimum(1, (2 * bar - t_bar) / 0.4)
    y = np.zeros_like(pad); acc = 0.0; c = 0.035
    for i in range(0, len(pad)):
        acc += c * (pad[i] - acc); y[i] = acc
    add(y * a, st, 0.0, 0.05)
    # bass
    bt = np.arange(int(BEAT * SR)) / SR
    for b in range(8):
        root = ch[0] - 24
        s = np.sin(2 * np.pi * f(root) * bt) + 0.3 * np.sin(4 * np.pi * f(root) * bt)
        add(s * env(len(bt), 0.005, 0.25), st + b * BEAT, 0, 0.16)
    # pluck arpeggio (16ths)
    arp = ch + [ch[0] + 12, ch[1] + 12, ch[2] + 12, ch[1] + 12, ch[0] + 12]
    pt = np.arange(int(0.5 * SR)) / SR
    for s16 in range(32):
        n = arp[s16 % len(arp)] + 12
        tone = np.sin(2 * np.pi * f(n) * pt) + 0.5 * np.sin(2 * np.pi * 2 * f(n) * pt) * np.exp(-pt * 18)
        add(tone * env(len(pt), 0.002, 0.12), st + s16 * BEAT / 4, 0.35 if s16 % 2 else -0.35, 0.07)
# drums start after 4 bars
kt = np.arange(int(0.35 * SR)) / SR
kick = np.sin(2 * np.pi * (45 * kt + 110 * (1 - np.exp(-kt * 30)) / 30)) * np.exp(-kt * 9)
rng = np.random.default_rng(7)
hat = rng.standard_normal(int(0.05 * SR)); hat = np.diff(hat, prepend=0) * env(len(hat), 0.001, 0.015)
snare = rng.standard_normal(int(0.2 * SR)) * env(int(0.2 * SR), 0.001, 0.06)
beats = int(DUR / BEAT)
for b in range(beats):
    tb = b * BEAT
    if tb < 4 * BEAT or tb > DUR - 2 * BEAT: continue
    add(kick, tb, 0, 0.5)
    add(hat, tb + BEAT / 2, 0.2, 0.12)
    if b % 2 == 1: add(snare, tb, -0.1, 0.13)
# simple stereo echo
d = int(SR * BEAT * 0.75)
for buf, other in ((L, R), (R, L)):
    pass
Le = L.copy(); Re = R.copy()
Le[d:] += 0.25 * R[:-d]; Re[d:] += 0.25 * L[:-d]
out = np.stack([Le, Re], 1)
fade = np.ones(N); fi = int(1.5 * SR); fo = int(3 * SR)
fade[:fi] = np.linspace(0, 1, fi); fade[-fo:] = np.linspace(1, 0, fo)
out *= fade[:, None]
out /= np.max(np.abs(out)) * 1.12
w = wave.open(sys.argv[1], 'wb'); w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR)
w.writeframes((out * 32767).astype('<i2').tobytes()); w.close()
