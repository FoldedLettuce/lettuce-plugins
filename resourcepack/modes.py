#!/usr/bin/env python3
"""Draws one themed pack per game mode (football has its own, build.py) into dist/modes/. Needs Pillow and ffmpeg.

Each pack only overrides vanilla textures and sounds, so players without it just see vanilla."""
import hashlib, io, json, math, random, struct, subprocess, tempfile, wave, zipfile
from pathlib import Path
from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
OUT = HERE / "dist" / "modes"
MC = "assets/minecraft/"
CLEAR, INK, WHITE = (0, 0, 0, 0), (22, 20, 26, 255), (245, 245, 245, 255)
WOOD, DARKWOOD, STEEL, DARKSTEEL = (150, 105, 60, 255), (95, 62, 35, 255), (190, 196, 205, 255), (90, 96, 108, 255)

def rgb(h, a=255):
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4)) + (a,)

def mix(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3)) + (255,)

# key: name, main, accent, glow, motif, armor pattern, scale (semitones), waveform
THEMES = {
    "ric": ("Random Items", "e0413c", "ffd23f", "5ee7ff", "question", "checks", [0, 4, 7, 12], "square"),
    "deathswap": ("Death Swap", "7b3fe4", "2ee6c9", "ff77e1", "swap", "diag", [0, 3, 6, 12], "saw"),
    "blockshuffle": ("Block Shuffle", "4caf50", "b5e655", "fff2a8", "cube", "checks", [0, 2, 4, 9], "triangle"),
    "manhunt": ("Manhunt", "b3202a", "f08a24", "ffe1b0", "eye", "camo", [0, 3, 7, 10], "saw"),
    "hitman": ("Hitman", "2b2b33", "c1121f", "d9d9d9", "target", "pinstripe", [0, 1, 7, 8], "triangle"),
    "speedrun": ("Speedrun", "1e9bd7", "7dffb2", "ffffff", "bolt", "diag", [0, 7, 12, 19], "square"),
    "bingo": ("Bingo", "f2b705", "d7263d", "fff6d6", "grid", "checks", [0, 4, 7, 9], "triangle"),
    "deathshuffle": ("Death Shuffle", "5a0f14", "b8b8a8", "ff4d4d", "skull", "bones", [0, 1, 5, 6], "saw"),
    "survivalgames": ("Survival Games", "c9781f", "6b8e23", "ffe08a", "chevron", "camo", [0, 5, 7, 12], "triangle"),
    "copsandrobbers": ("Cops and Robbers", "1f4e9b", "ff8c1a", "ffe14d", "badge", "stripes", [0, 4, 5, 7], "square"),
    "oneinthechamber": ("One in the Chamber", "e8b923", "7a1f1f", "fff3b0", "target", "pinstripe", [0, 7, 9, 12], "square"),
    "zombies": ("Zombies", "3f6b2a", "8f1d1d", "9dff57", "skull", "camo", [0, 1, 3, 6], "saw"),
    "hideandseek": ("Hide and Seek", "d65db1", "845ec2", "ffe3f6", "question", "bricks", [0, 2, 7, 11], "triangle"),
    "partygames": ("Party Games", "ff5fa2", "36c5f0", "ffe45e", "star", "confetti", [0, 4, 7, 11], "square"),
}

MOTIFS = {
    "question": [".###.", "#...#", "..##.", ".....", "..#.."], "swap": ["..#..", "..##.", "#####", ".##..", "..#.."],
    "cube": ["#####", "#.#.#", "#####", "#.#.#", "#####"], "eye": [".....", ".###.", "##.##", ".###.", "....."],
    "target": [".###.", "#...#", "#.#.#", "#...#", ".###."], "bolt": ["...#.", "..#..", ".###.", "..#..", ".#..."],
    "grid": ["#.#.#", ".....", "#.#.#", ".....", "#.#.#"], "skull": [".###.", "#.#.#", "#####", ".###.", ".#.#."],
    "chevron": ["..#..", ".#.#.", "#.#.#", ".#.#.", "#...#"], "badge": ["..#..", "#####", ".###.", ".###.", "#...#"],
    "star": ["..#..", "..#..", "#####", ".###.", ".#.#."],
}

def canvas(w=16, h=16):
    im = Image.new("RGBA", (w, h), CLEAR)
    return im, ImageDraw.Draw(im)

def outline(im):
    out = im.copy()
    for y in range(im.height):
        for x in range(im.width):
            if im.getpixel((x, y))[3]: continue
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                a, b = x + dx, y + dy
                if 0 <= a < im.width and 0 <= b < im.height and im.getpixel((a, b))[3]:
                    out.putpixel((x, y), INK); break
    return out

def stamp(d, motif, x, y, c):
    for r, row in enumerate(MOTIFS[motif]):
        for i, ch in enumerate(row):
            if ch == "#": d.point((x + i, y + r), fill=c)

class T:
    def __init__(self, key):
        n, m, a, g, self.motif, self.pattern, self.scale, self.wave = THEMES[key]
        self.key, self.name, self.main, self.accent, self.glow = key, n, rgb(m), rgb(a), rgb(g)

# ---------------------------------------------------------------- items
def sword(t, blade):
    im, d = canvas()
    d.line([5, 10, 13, 2], fill=blade); d.line([6, 10, 13, 3], fill=blade); d.line([5, 9, 12, 2], fill=mix(blade, WHITE, .55))
    d.point((14, 1), fill=blade)
    d.line([3, 8, 8, 13], fill=t.accent); d.line([4, 8, 8, 12], fill=mix(t.accent, INK, .3))
    d.line([2, 13, 4, 11], fill=t.main); d.line([3, 13, 4, 12], fill=mix(t.main, INK, .35))
    d.rectangle([1, 13, 2, 14], fill=t.glow); d.point((9, 6), fill=t.glow)
    return outline(im)

def axe(t, head):
    im, d = canvas()
    d.line([2, 14, 11, 5], fill=WOOD); d.line([3, 14, 11, 6], fill=DARKWOOD)
    d.polygon([(7, 2), (11, 1), (14, 4), (13, 9), (11, 7), (9, 5)], fill=head)
    d.line([12, 2, 14, 5], fill=mix(head, WHITE, .5)); d.line([4, 12, 5, 11], fill=t.main); d.line([8, 8, 9, 7], fill=t.accent)
    return outline(im)

def bow(t, pull=-1):
    im, d = canvas()
    d.line([2, 4, 5, 2, 9, 2, 12, 4], fill=t.main); d.line([12, 4, 14, 7, 14, 11, 12, 13], fill=t.main)
    d.point([(5, 3), (9, 3), (13, 7), (13, 11)], fill=mix(t.main, INK, .35))
    d.rectangle([11, 3, 12, 4], fill=t.accent); d.point([(2, 4), (12, 13)], fill=t.glow)
    if pull < 0:
        d.line([2, 4, 12, 13], fill=WHITE)
    else:
        n = (6 - pull, 10 + pull)
        d.line([(2, 4), n], fill=WHITE); d.line([n, (12, 13)], fill=WHITE)
        d.line([n, (13, 3)], fill=WOOD); d.polygon([(14, 1), (11, 2), (13, 4)], fill=t.glow); d.point(n, fill=t.accent)
    return outline(im)

def arrow(t):
    im, d = canvas()
    d.line([4, 12, 12, 4], fill=WOOD); d.polygon([(14, 1), (9, 3), (12, 6)], fill=t.glow)
    for o in (0, 2):
        d.line([1 + o, 11 - o, 4 + o, 11 - o], fill=t.main); d.line([4 + o, 12 - o, 4 + o, 14 - o], fill=t.accent)
    return outline(im)

def gun(t, kind):
    im, d = canvas()
    body, trim = DARKSTEEL, t.glow
    if kind == "pistol":
        d.rectangle([3, 5, 13, 7], fill=STEEL); d.rectangle([3, 8, 10, 8], fill=body); d.polygon([(3, 9), (6, 9), (5, 13), (2, 13)], fill=t.accent)
        d.arc([6, 7, 9, 11], 0, 180, fill=body); d.point([(12, 4), (4, 4)], fill=body); d.line([5, 6, 11, 6], fill=trim)
    elif kind == "smg":
        d.rectangle([2, 5, 11, 8], fill=body); d.rectangle([12, 6, 15, 6], fill=STEEL); d.rectangle([7, 9, 8, 13], fill=t.main)
        d.polygon([(3, 9), (5, 9), (4, 12), (2, 12)], fill=t.accent); d.line([0, 6, 1, 9], fill=body); d.line([3, 6, 10, 6], fill=trim)
    elif kind == "shotgun":
        d.rectangle([5, 5, 15, 6], fill=STEEL); d.rectangle([5, 7, 14, 7], fill=body); d.rectangle([8, 8, 11, 9], fill=t.accent)
        d.polygon([(0, 9), (1, 6), (5, 5), (5, 8), (3, 11), (0, 12)], fill=WOOD); d.point((14, 4), fill=trim); d.line([1, 9, 4, 7], fill=DARKWOOD)
    else:  # the golden hoe: a ray gun style rifle
        d.ellipse([3, 4, 10, 10], fill=t.main); d.rectangle([9, 6, 13, 8], fill=STEEL)
        for x in (10, 12): d.line([x, 4, x, 10], fill=t.accent)
        d.ellipse([13, 5, 15, 9], fill=t.glow); d.polygon([(3, 10), (6, 10), (4, 14), (2, 14)], fill=body)
        d.ellipse([5, 5, 7, 7], fill=t.glow); d.line([0, 7, 2, 7], fill=STEEL)
    return outline(im)

def orb(t, c, motif=True):
    im, d = canvas()
    d.ellipse([2, 2, 13, 13], fill=mix(c, INK, .3)); d.ellipse([3, 2, 12, 11], fill=c); d.rectangle([4, 4, 5, 5], fill=mix(c, WHITE, .75))
    if motif: stamp(d, t.motif, 6, 6, t.glow)
    return outline(im)

def apple(t, skin):
    im, d = canvas()
    d.ellipse([2, 5, 9, 14], fill=skin); d.ellipse([6, 5, 13, 14], fill=skin); d.rectangle([5, 7, 10, 13], fill=skin)
    d.line([8, 5, 9, 2], fill=DARKWOOD); d.polygon([(9, 3), (13, 1), (12, 4)], fill=t.main); d.point([(4, 7), (4, 8), (5, 7)], fill=WHITE)
    stamp(d, t.motif, 6, 8, mix(skin, INK, .4))
    return outline(im)

def food(t, c):
    im, d = canvas()
    d.rounded_rectangle([1, 5, 14, 12], 3, fill=c); d.line([3, 6, 12, 6], fill=mix(c, WHITE, .4))
    d.rectangle([5, 5, 10, 12], fill=t.main); stamp(d, t.motif, 6, 7, t.glow)
    return outline(im)

def rod(t, cast=False):
    im, d = canvas()
    d.line([2, 14, 12, 2], fill=t.main); d.line([3, 14, 12, 3], fill=mix(t.main, INK, .35)); d.line([2, 14, 4, 12], fill=t.accent)
    if not cast:
        d.line([13, 2, 13, 11], fill=WHITE); d.rectangle([12, 11, 14, 13], fill=t.glow)
    return outline(im)

def lighter(t):
    im, d = canvas()
    d.rectangle([4, 8, 11, 14], fill=t.main); d.rectangle([4, 6, 11, 7], fill=STEEL)
    d.polygon([(8, 0), (11, 4), (9, 6), (6, 6), (5, 3), (7, 4)], fill=rgb("ff7a18")); d.point([(8, 4), (8, 5), (7, 5)], fill=rgb("ffe45e"))
    stamp(d, t.motif, 5, 9, t.glow)
    return outline(im)

def totem(t):
    im, d = canvas()
    d.rectangle([5, 1, 10, 6], fill=t.accent); d.rectangle([2, 7, 13, 9], fill=t.main); d.rectangle([5, 7, 10, 14], fill=t.main)
    d.point([(6, 3), (9, 3)], fill=t.glow); d.line([6, 5, 9, 5], fill=INK); stamp(d, t.motif, 6, 9, t.glow)
    return outline(im)

def paper(t):
    im, d = canvas()
    d.rectangle([3, 1, 12, 14], fill=rgb("f3ead2")); d.rectangle([3, 1, 12, 3], fill=t.main)
    stamp(d, t.motif, 5, 6, t.accent); d.line([5, 12, 10, 12], fill=DARKSTEEL)
    return outline(im)

def keyitem(t):
    im, d = canvas()
    d.ellipse([1, 1, 8, 8], fill=t.glow); d.ellipse([3, 3, 6, 6], fill=CLEAR)
    d.line([7, 7, 13, 13], fill=t.glow, width=2); d.line([11, 11, 9, 13], fill=t.glow); d.line([13, 13, 11, 15], fill=t.glow)
    return outline(im)

def baton(t):
    im, d = canvas()
    d.line([3, 12, 12, 3], fill=t.main, width=3); d.line([2, 14, 4, 12], fill=INK, width=2); d.line([6, 8, 8, 6], fill=t.glow)
    return outline(im)

def gem(t, c):
    im, d = canvas()
    d.polygon([(8, 1), (13, 6), (11, 13), (5, 13), (2, 6)], fill=c); d.polygon([(8, 1), (10, 6), (8, 13), (5, 6)], fill=mix(c, WHITE, .35))
    d.point((6, 5), fill=WHITE)
    return outline(im)

def ingot(t, c):
    im, d = canvas()
    d.polygon([(1, 9), (5, 4), (14, 4), (14, 7), (10, 12), (1, 12)], fill=c); d.polygon([(1, 9), (5, 4), (14, 4), (10, 9)], fill=mix(c, WHITE, .4))
    stamp(d, t.motif, 6, 4, t.main)
    return outline(im)

def compass(t, i):
    im, d = canvas()
    d.ellipse([1, 1, 14, 14], fill=t.main); d.ellipse([3, 3, 12, 12], fill=rgb("14141c"))
    d.point([(8, 3), (3, 8), (12, 8), (8, 12)], fill=t.accent)
    a = (i - 16) / 32 * math.tau
    d.line([8, 8, round(8 + 4.4 * math.sin(a)), round(8 - 4.4 * math.cos(a))], fill=t.glow)
    d.line([8, 8, round(8 - 3 * math.sin(a)), round(8 + 3 * math.cos(a))], fill=STEEL)
    d.point((8, 8), fill=WHITE)
    return outline(im)

def items(t):
    out = {}
    for mat, c in (("wooden", WOOD), ("stone", rgb("8d8d8d")), ("iron", STEEL), ("golden", rgb("ffd23f")), ("diamond", rgb("5ee7e0")), ("netherite", rgb("57484f"))):
        out[f"{mat}_sword"] = sword(t, c); out[f"{mat}_axe"] = axe(t, c)
    out["bow"] = bow(t)
    for n in range(3): out[f"bow_pulling_{n}"] = bow(t, n)
    out["arrow"] = arrow(t)
    for mat, kind in (("wooden", "pistol"), ("stone", "smg"), ("iron", "shotgun"), ("golden", "rifle")):
        if t.key == "zombies": out[f"{mat}_hoe"] = gun(t, kind)
    out["golden_apple"] = apple(t, rgb("ffcb2e")); out["apple"] = apple(t, rgb("d63a30"))
    for n, c in (("bread", "d29a4a"), ("cooked_beef", "8a4b2a"), ("cooked_porkchop", "d8955c"), ("cooked_chicken", "d9a05f"), ("melon_slice", "e8484b")):
        out[n] = food(t, rgb(c))
    out["ender_pearl"] = orb(t, t.main); out["ender_eye"] = orb(t, t.accent); out["snowball"] = orb(t, rgb("eef6ff"), False)
    out["slime_ball"] = orb(t, rgb("7bd35a")); out["magma_cream"] = orb(t, rgb("e8782a")); out["fire_charge"] = orb(t, rgb("40241c"))
    out["fishing_rod"] = rod(t); out["fishing_rod_cast"] = rod(t, True)
    out["flint_and_steel"] = lighter(t); out["totem_of_undying"] = totem(t); out["paper"] = paper(t); out["name_tag"] = paper(t)
    out["tripwire_hook_item"] = keyitem(t); out["stick"] = baton(t); out["blaze_rod"] = baton(t)
    out["emerald"] = gem(t, rgb("35d07f")); out["diamond"] = gem(t, rgb("5ee7e0")); out["nether_star"] = gem(t, t.glow)
    out["iron_ingot"] = ingot(t, STEEL); out["gold_ingot"] = ingot(t, rgb("ffd23f"))
    del out["tripwire_hook_item"]
    if t.key == "copsandrobbers": out["trial_key"] = keyitem(t)
    for i in range(32): out[f"compass_{i:02d}"] = compass(t, i)
    return out

# ---------------------------------------------------------------- HUD
HEART = [".##.##.", "#######", "#######", ".#####.", "..###..", "...#..."]

def heart(t, half=False):
    im, d = canvas(9, 9)
    for r, row in enumerate(HEART):
        for c, ch in enumerate(row):
            if ch == "#" and not (half and c > 3): d.point((c + 1, r + 1), fill=t.main if r > 2 else mix(t.main, WHITE, .2))
    d.point((2, 2), fill=t.glow)
    return im

def heart_box(t, c):
    im, d = canvas(9, 9)
    for r, row in enumerate(HEART):
        for i, ch in enumerate(row):
            if ch == "#": d.point((i + 1, r + 1), fill=rgb("2a2a30"))
    full = outline(im); 
    for y in range(9):
        for x in range(9):
            if full.getpixel((x, y)) == INK: full.putpixel((x, y), c)
    return full

def crosshair(t):
    im, d = canvas(15, 15)
    w = WHITE
    if t.motif in ("target", "eye", "badge"):
        d.ellipse([3, 3, 11, 11], outline=w); d.point((7, 7), fill=w)
        for p in ([7, 1, 7, 3], [7, 11, 7, 13], [1, 7, 3, 7], [11, 7, 13, 7]): d.line(p, fill=w)
    elif t.motif == "skull":
        for p in ([2, 7, 5, 7], [9, 7, 12, 7], [7, 9, 7, 12]): d.line(p, fill=w)
        d.point((7, 7), fill=w)
    elif t.motif in ("star", "question", "bolt"):
        for p in ([4, 4, 5, 5], [9, 9, 10, 10], [10, 4, 9, 5], [4, 10, 5, 9]): d.line(p, fill=w)
        d.point((7, 7), fill=w)
    else:
        d.line([7, 4, 7, 10], fill=w); d.line([4, 7, 10, 7], fill=w)
    return im

# ---------------------------------------------------------------- armor: greyscale on leather so team dye still shows
def shade(t, x, y, r):
    p = t.pattern
    if p == "stripes": v = 245 if (y // 2) % 2 == 0 else 85
    elif p == "pinstripe": v = 235 if x % 3 == 0 else 130
    elif p == "checks": v = 235 if (x // 2 + y // 2) % 2 == 0 else 160
    elif p == "diag": v = 245 if (x + y) % 5 < 2 else 150
    elif p == "bricks": v = 100 if y % 3 == 2 or (x + (y // 3) * 2) % 4 == 0 else 215
    elif p == "bones": v = 245 if y % 3 == 0 and 1 < x % 8 < 6 or x % 8 == 4 else 80
    elif p == "confetti": v = r.choice((130, 170, 190, 255))
    else: v = (110, 160, 215)[int((math.sin(x * .9) + math.sin(y * 1.3 + x * .4) + 2) * .74) % 3]
    return (v, v, v, 255)

def armor(t, legs):
    im, d = canvas(64, 32); r = random.Random(t.key + str(legs))
    # (x, y, w, h) regions of the equipment sheet
    regions = [(0, 20, 16, 12), (4, 16, 8, 4), (16, 20, 24, 12), (20, 16, 16, 4)]
    if not legs: regions += [(0, 8, 32, 8), (8, 0, 16, 8), (40, 20, 16, 12), (44, 16, 8, 4)]
    for x, y, w, h in regions:
        for j in range(y, y + h):
            for i in range(x, x + w):
                if legs and x == 16 and j < 27: continue
                if not legs and x == 0 and j < 26: continue
                if not legs and y == 8 and 9 <= i < 15 and j > 9: continue  # open face
                im.putpixel((i, j), shade(t, i, j, r))
    if not legs:
        stamp(d, t.motif, 21, 22, WHITE)
    return im

# ---------------------------------------------------------------- sounds, synthesised so nothing is borrowed
RATE = 44100

def tone(wavekind, freq, secs, vol=.35):
    out = []
    for i in range(int(RATE * secs)):
        s = i / RATE; ph = (freq * s) % 1
        if wavekind == "square": v = .6 if ph < .5 else -.6
        elif wavekind == "saw": v = (2 * ph - 1) * .7
        else: v = 4 * abs(ph - .5) - 1
        env = min(1, s / .008) * max(0, 1 - s / secs) ** 1.5
        out.append(v * env * vol)
    return out

def seq(t, steps, base=440):
    out = []
    for semi, secs in steps: out += tone(t.wave, base * 2 ** (semi / 12), secs)
    return out

def ogg(samples):
    with tempfile.TemporaryDirectory() as tmp:
        w, o = Path(tmp) / "a.wav", Path(tmp) / "a.ogg"
        with wave.open(str(w), "wb") as f:
            f.setnchannels(1); f.setsampwidth(2); f.setframerate(RATE)
            f.writeframes(b"".join(struct.pack("<h", int(max(-1, min(1, s)) * 30000)) for s in samples))
        subprocess.run(["ffmpeg", "-v", "error", "-i", str(w), "-c:a", "libvorbis", "-q:a", "3", "-fflags", "+bitexact",
                        "-flags:a", "+bitexact", "-serial_offset", "1", "-map_metadata", "-1", str(o)], check=True)
        return o.read_bytes()

def sounds(t):
    a, b, c, e = t.scale
    return {
        "ui.toast.challenge_complete": ("win", seq(t, [(a, .13), (b, .13), (c, .13), (e, .3), (c, .12), (e, .7)])),
        "entity.player.levelup": ("level", seq(t, [(a, .07), (c, .07), (e, .25)], 523)),
        "block.note_block.pling": ("pling", seq(t, [(e, .22)], 440)),
        "block.note_block.chime": ("chime", seq(t, [(c, .1), (e, .3)], 660)),
        "block.note_block.bell": ("bell", seq(t, [(e, .1), (b, .35)], 587)),
        "entity.experience_orb.pickup": ("orb", seq(t, [(c, .05), (e, .1)], 784)),
    }

def pack(key):
    t = T(key); files = {}
    def png(path, img):
        b = io.BytesIO(); img.save(b, "PNG"); files[path] = b.getvalue()
    art = items(t)
    for n, im in art.items(): png(MC + f"textures/item/{n}.png", im)
    hud = MC + "textures/gui/sprites/hud/"
    png(hud + "heart/full.png", heart(t)); png(hud + "heart/half.png", heart(t, True))
    png(hud + "heart/container.png", heart_box(t, INK)); png(hud + "heart/container_blinking.png", heart_box(t, WHITE))
    png(hud + "crosshair.png", crosshair(t))
    png(MC + "textures/entity/equipment/humanoid/leather.png", armor(t, False))
    png(MC + "textures/entity/equipment/humanoid_leggings/leather.png", armor(t, True))
    index = {}
    for event, (name, samples) in sounds(t).items():
        files[f"assets/lettuce/sounds/{key}/{name}.ogg"] = ogg(samples)
        index[event] = {"replace": True, "sounds": [f"lettuce:{key}/{name}"]}
    files[MC + "sounds.json"] = json.dumps(index, indent=1, sort_keys=True).encode()
    files["pack.mcmeta"] = json.dumps({"pack": {"description": f"Lettuce MC {t.name}", "min_format": [97, 1], "max_format": [97, 1]}}).encode()
    icon, d = canvas(); d.rectangle([0, 0, 15, 15], fill=t.main); d.rectangle([2, 2, 13, 13], fill=t.accent)
    big, bd = canvas(5, 5); stamp(bd, t.motif, 0, 0, t.glow); icon.alpha_composite(big.resize((10, 10), Image.NEAREST), (3, 3))
    png("pack.png", icon.resize((128, 128), Image.NEAREST))
    z = io.BytesIO()
    with zipfile.ZipFile(z, "w") as f:
        for path in sorted(files):
            info = zipfile.ZipInfo(path, (2020, 1, 1, 0, 0, 0)); info.compress_type = zipfile.ZIP_DEFLATED
            f.writestr(info, files[path])
    data = z.getvalue(); name = f"{key}-{hashlib.sha1(data).hexdigest()[:10]}.zip"
    (OUT / name).write_bytes(data)
    return name, len(data), t, art

if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    for old in OUT.glob("*.zip"): old.unlink()
    lines, rows = [], []
    for key in THEMES:
        name, size, t, art = pack(key)
        lines.append(f"{key} {name}"); rows.append((t, art)); print(name, size)
    (OUT / "index.txt").write_text("\n".join(lines) + "\n")
    # preview sheet (not part of any pack)
    show = ["iron_sword", "golden_axe", "bow", "arrow", "golden_apple", "ender_pearl", "compass_16", "fishing_rod", "totem_of_undying", "flint_and_steel"]
    sheet = Image.new("RGBA", (150 + 17 * 15, 18 * len(rows) + 22), rgb("3c424a")); d = ImageDraw.Draw(sheet)
    for r, (t, art) in enumerate(rows):
        y = 2 + r * 18; d.text((3, y + 3), t.name, fill=WHITE)
        for i, n in enumerate(show): sheet.alpha_composite(art[n], (112 + i * 17, y))
        sheet.alpha_composite(heart(t), (112 + 10 * 17 + 4, y + 3)); sheet.alpha_composite(crosshair(t), (112 + 11 * 17, y))
        a = armor(t, False); tint = a.crop((20, 20, 28, 32)); sheet.alpha_composite(tint, (112 + 12 * 17 + 6, y + 2))
    z = art  # last row is Party Games
    y = 2 + len(rows) * 18; d.text((3, y + 3), "Zombies guns", fill=WHITE)
    for i, k in enumerate(("pistol", "smg", "shotgun", "rifle")): sheet.alpha_composite(gun(T("zombies"), k), (112 + i * 17, y))
    sheet.resize((sheet.width * 4, sheet.height * 4), Image.NEAREST).save("/tmp/mode-packs-preview.png")
