#!/usr/bin/env python3
"""Draws one themed pack per game mode (football has its own, build.py) into dist/modes/. Needs Pillow, numpy and ffmpeg.

`python3 modes.py` rebuilds every pack, `python3 modes.py zombies` rebuilds just that one and leaves the other zips alone.

Each pack only overrides vanilla textures and sounds, so players without it just see vanilla."""
import hashlib, io, json, math, random, struct, subprocess, sys, tempfile, wave, zipfile
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw
sys.path.insert(0, str(Path(__file__).resolve().parent))
import zombies as zm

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
    "baseball": ("Baseball", "c8202f", "1c3f94", "fff6e0", "target", "pinstripe", [0, 4, 7, 12], "triangle"),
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

def bullet():
    im, d = canvas()
    d.line([4, 11, 9, 6], fill=rgb("d9a441"), width=3); d.polygon([(8, 4), (13, 2), (11, 7)], fill=rgb("c0703a"))
    d.line([3, 10, 5, 12], fill=rgb("8a6420"))
    return outline(im)

def baseball():
    """The snowball, which is what the pitcher throws and what the ball in the air is drawn with."""
    im, d = canvas()
    d.ellipse([2, 2, 13, 13], fill=rgb("f4f1ea"), outline=INK)
    red = rgb("c8202f")
    for y in (4, 5, 10, 11):
        d.point((4 if y < 8 else 4, y), fill=red); d.point((11, y), fill=red)
    for y in (4, 6, 9, 11): d.point((5 if y in (4, 11) else 4, y), fill=red); d.point((10 if y in (4, 11) else 11, y), fill=red)
    d.point((5, 3), fill=rgb("d9d4c8")); d.point((4, 4), fill=WHITE)
    return im

def bat(tilt=0):
    """The batter's bow, drawn as a wooden bat running from the handle at the bottom left to the barrel."""
    im, d = canvas()
    d.line([2 + tilt, 13, 9 + tilt, 6], fill=rgb("d9a86a"), width=2)
    d.line([8 + tilt, 7, 13, 2], fill=rgb("e8bd7e"), width=3)
    d.line([1 + tilt, 14, 2 + tilt, 13], fill=rgb("3a2a1d"), width=2)
    d.point([(12, 2), (13, 3)], fill=rgb("f6d8a6"))
    return outline(im)

def items(t):
    """Loot keeps its vanilla look. Only stand-ins are redrawn: the Cops and Robbers gun (the Zombies guns are 3D models, see zombies.py)
    and the Baseball ball and bat."""
    out = {}
    if t.key == "copsandrobbers": out["arrow"] = bullet()
    if t.key == "baseball":
        out["snowball"] = baseball()
        for n in ("bow", "bow_pulling_0", "bow_pulling_1", "bow_pulling_2"): out[n] = bat()
    return out

# the Cops and Robbers bow, as a solid handgun with the barrel pointing away from you (north)
def gun_model(files, png):
    def solid(n, c): png(f"assets/lettuce/textures/item/{n}.png", Image.new("RGBA", (16, 16), c))
    solid("gun_slide", rgb("4a4f5a")); solid("gun_frame", rgb("2a2c33")); solid("gun_grip", rgb("5a3d28")); solid("gun_sight", rgb("ffe14d"))
    def cube(a, b, tex):
        return {"from": a, "to": b, "faces": {f: {"texture": tex, "uv": [0, 0, 16, 16]} for f in ("north", "south", "east", "west", "up", "down")}}
    parts = [cube([6.5, 8, 0], [9.5, 11, 13], "#slide"), cube([7, 6.5, 2], [9, 8, 13], "#frame"),
             cube([7, 0.5, 9.5], [9, 6.5, 13], "#grip"), cube([7.5, 4.5, 7], [8.5, 5, 9.5], "#frame"),
             cube([7.5, 5, 7], [8.5, 6.5, 7.5], "#frame"), cube([7.5, 11, 0.5], [8.5, 12, 1.5], "#sight"),
             cube([7, 11, 11.5], [9, 11.8, 12.5], "#frame")]
    def pose(rot, move, size): return {"rotation": rot, "translation": move, "scale": [size] * 3}
    model = {"textures": {n: f"lettuce:item/gun_{n}" for n in ("slide", "frame", "grip", "sight")} | {"particle": "lettuce:item/gun_slide"},
             "gui_light": "front", "elements": parts,
             "display": {"gui": pose([20, -70, 0], [0, 1, 0], 1.0), "ground": pose([0, 0, 0], [0, 3, 0], .5),
                         "fixed": pose([0, 90, 0], [0, 0, 0], 1.0),
                         "firstperson_righthand": pose([0, 4, 0], [1, 2, 0], .75), "firstperson_lefthand": pose([0, -4, 0], [1, 2, 0], .75),
                         "thirdperson_righthand": pose([0, 0, 0], [0, 2, -2], .65), "thirdperson_lefthand": pose([0, 0, 0], [0, 2, -2], .65)}}
    files["assets/lettuce/models/item/gun.json"] = json.dumps(model, sort_keys=True).encode()
    files[MC + "items/bow.json"] = json.dumps({"model": {"type": "minecraft:model", "model": "lettuce:item/gun"}}).encode()

def gunshot():
    r = random.Random(5); low = 0.0; out = []
    for i in range(int(RATE * .45)):
        s = i / RATE; n = r.uniform(-1, 1); low += .12 * (n - low)
        out.append(n * .8 * math.exp(-s * 45) + low * 1.6 * math.exp(-s * 11) + .5 * math.sin(2 * math.pi * (110 - 120 * s) * s) * math.exp(-s * 14))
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
    pcm = (np.clip(np.asarray(samples, dtype=float), -1, 1) * 30000).astype("<i2").tobytes()
    with tempfile.TemporaryDirectory() as tmp:
        w, o = Path(tmp) / "a.wav", Path(tmp) / "a.ogg"
        with wave.open(str(w), "wb") as f:
            f.setnchannels(1); f.setsampwidth(2); f.setframerate(RATE)
            f.writeframes(pcm)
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
    events = sounds(t)
    if key == "copsandrobbers":  # prison stripes under the team dye, and the gun
        png(MC + "textures/entity/equipment/humanoid/leather.png", armor(t, False))
        png(MC + "textures/entity/equipment/humanoid_leggings/leather.png", armor(t, True))
        gun_model(files, png)
        events["entity.arrow.shoot"] = ("gunshot", gunshot())
    if key == "baseball":  # pinstripes under the team dye
        png(MC + "textures/entity/equipment/humanoid/leather.png", armor(t, False))
        png(MC + "textures/entity/equipment/humanoid_leggings/leather.png", armor(t, True))
    if key == "zombies": zm.build(files, png, ogg)   # 3D guns, gunshots, reloads and the mystery box sounds
    index = {}
    for event, (name, samples) in events.items():
        files[f"assets/lettuce/sounds/{key}/{name}.ogg"] = ogg(samples)
        index[event] = {"replace": True, "sounds": [f"lettuce:{key}/{name}"]}
    files[MC + "sounds.json"] = json.dumps(index, indent=1, sort_keys=True).encode()
    files["pack.mcmeta"] = json.dumps({"pack": {"description": f"Lettuce MC {t.name}", "pack_format": 46, "supported_formats": [18, 999], "min_format": 18, "max_format": 999}}).encode()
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
    only = [k for k in sys.argv[1:] if k in THEMES]
    if sys.argv[1:] and not only: sys.exit("unknown pack, one of: " + ", ".join(THEMES))
    if only:
        # rebuild just these packs: old zips stay (older jars still download theirs) and only their index lines change
        lines = dict(l.split(" ") for l in (OUT / "index.txt").read_text().split("\n") if l)
        for key in only:
            name, size, t, art = pack(key)
            lines[key] = name; print(name, size)
        (OUT / "index.txt").write_text("\n".join(f"{k} {v}" for k, v in lines.items()) + "\n")
        sys.exit(0)
    for old in OUT.glob("*.zip"): old.unlink()
    lines, rows = [], []
    for key in THEMES:
        name, size, t, art = pack(key)
        lines.append(f"{key} {name}"); rows.append((t, art)); print(name, size)
    (OUT / "index.txt").write_text("\n".join(lines) + "\n")
    # preview sheet (not part of any pack)
    sheet = Image.new("RGBA", (190, 18 * len(rows) + 40), rgb("3c424a")); d = ImageDraw.Draw(sheet)
    for r, (t, art) in enumerate(rows):
        y = 2 + r * 18; d.text((3, y + 3), t.name, fill=WHITE)
        sheet.alpha_composite(heart(t), (130, y + 3)); sheet.alpha_composite(crosshair(t), (150, y))
    y = 4 + len(rows) * 18
    d.text((3, y + 3), "C&R bullet", fill=WHITE); sheet.alpha_composite(bullet(), (112, y))
    sheet.resize((sheet.width * 4, sheet.height * 4), Image.NEAREST).save("/tmp/mode-packs-preview.png")
