#!/usr/bin/env python3
"""Draws the football pack and writes dist/football-<hash>.zip. Needs Pillow, numpy and ffmpeg. Run from anywhere."""
import hashlib, io, json, math, random, struct, subprocess, tempfile, wave, zipfile
from pathlib import Path
import sys
from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
FILES = {}
NS = "assets/lettuce/"
WHITE, BLACK, GREY, CLEAR = (245, 245, 245, 255), (28, 28, 30, 255), (150, 155, 162, 255), (0, 0, 0, 0)
GOLD, CREAM = (255, 194, 14, 255), (255, 240, 196, 255)
# main, shade, stripe, lettering, letter
TEAMS = {"whizzers": ((30, 122, 74, 255), (8, 94, 52, 255), GOLD, CREAM, "W"),
         "claudes": ((218, 119, 86, 255), (176, 88, 60, 255), CREAM, CREAM, "C"),
         "maxxs": ((31, 111, 214, 255), (14, 75, 160, 255), CREAM, CREAM, "M"),
         "bulls": ((200, 32, 46, 255), (140, 18, 30, 255), GOLD, CREAM, "B")}
LETTERS = {"W": ["#...#", "#...#", "#.#.#", "##.##", "#...#"], "C": [".####", "#....", "#....", "#....", ".####"],
           "M": ["#...#", "##.##", "#.#.#", "#...#", "#...#"], "B": ["####.", "#...#", "####.", "#...#", "####."]}

def put_json(path, data):
    FILES[path] = json.dumps(data, indent=1, sort_keys=True).encode()

def put_png(path, img):
    b = io.BytesIO(); img.save(b, "PNG"); FILES[path] = b.getvalue()

def box(d, x, y, w, h, c):
    d.rectangle([x, y, x + w - 1, y + h - 1], fill=c)

def jersey(main, dark, trim, ink, letter):
    """The helmet, jersey, sleeves and cleats layer (64x32)."""
    im = Image.new("RGBA", (64, 32), CLEAR); d = ImageDraw.Draw(im)
    # helmet shell with a centre stripe
    box(d, 8, 0, 8, 8, main)
    for x in (0, 16, 24):
        box(d, x, 8, 8, 8, main); box(d, x, 15, 8, 1, dark)
    box(d, 11, 0, 2, 8, trim); box(d, 27, 8, 2, 8, trim)
    for x in (3, 19):  # ear holes
        box(d, x, 12, 2, 2, dark)
    # front: brow, then an open face behind a grey facemask
    box(d, 8, 8, 8, 2, main); box(d, 11, 8, 2, 2, trim)
    for y in (12, 14):
        box(d, 8, y, 8, 1, GREY)
    for x in (8, 15):
        box(d, x, 10, 1, 5, main)
    box(d, 11, 12, 1, 3, GREY); box(d, 12, 12, 1, 3, GREY)
    # jersey body
    box(d, 20, 16, 8, 4, main); box(d, 16, 20, 24, 12, main)
    box(d, 22, 20, 4, 1, trim)  # collar
    for x in (16, 28):
        box(d, x, 20, 4, 12, dark)
    for ox in (21, 33):  # team letter on the chest and back
        for r, row in enumerate(LETTERS[letter]):
            for c, ch in enumerate(row):
                if ch == "#":
                    d.point((ox + c + (0 if ox == 21 else 1), 23 + r), fill=ink)
    # short sleeves with two stripes
    box(d, 44, 16, 4, 4, main); box(d, 40, 20, 16, 6, main)
    box(d, 40, 22, 16, 1, trim); box(d, 40, 24, 16, 1, trim)
    # cleats
    box(d, 0, 28, 16, 4, BLACK); box(d, 0, 28, 16, 1, WHITE); box(d, 0, 31, 16, 1, GREY); box(d, 8, 16, 4, 4, BLACK)
    return im

def pants(main, trim):
    im = Image.new("RGBA", (64, 32), CLEAR); d = ImageDraw.Draw(im)
    box(d, 16, 27, 24, 5, WHITE); box(d, 16, 27, 24, 1, BLACK)  # belt
    box(d, 4, 16, 4, 4, WHITE); box(d, 0, 20, 16, 9, WHITE)
    box(d, 1, 20, 2, 9, main); box(d, 9, 20, 2, 9, main); box(d, 3, 20, 1, 9, trim); box(d, 11, 20, 1, 9, trim)  # side stripes
    box(d, 0, 29, 16, 3, main)  # socks
    return im

for key, (main, dark, trim, ink, letter) in TEAMS.items():
    put_png(NS + f"textures/entity/equipment/humanoid/{key}.png", jersey(main, dark, trim, ink, letter))
    put_png(NS + f"textures/entity/equipment/humanoid_leggings/{key}.png", pants(main, GOLD if key in ("whizzers", "bulls") else CREAM))
    put_json(NS + f"equipment/{key}.json", {"layers": {
        "humanoid": [{"texture": f"lettuce:{key}"}], "humanoid_leggings": [{"texture": f"lettuce:{key}"}]}})

def item(name, img, model=None):
    put_png(NS + f"textures/item/{name}.png", img)
    put_json(NS + f"models/item/{name}.json", model or {"parent": "minecraft:item/generated", "textures": {"layer0": f"lettuce:item/{name}"}})
    put_json(NS + f"items/{name}.json", {"model": {"type": "minecraft:model", "model": f"lettuce:item/{name}"}})

# the ball: a pointed oval, 32x32, with laces and the two white stripes
ball = Image.new("RGBA", (32, 32), CLEAR)
rng = random.Random(7)
for y in range(32):
    for x in range(32):
        u = ((x - 15.5) + (15.5 - y)) / math.sqrt(2)   # along the ball, tilted up to the right
        v = ((x - 15.5) - (15.5 - y)) / math.sqrt(2)   # across it
        if abs(u) > 17: continue
        half = 9.2 * (1 - (u / 17) ** 2)
        if abs(v) > half: continue
        shade = 1.12 - 0.35 * (v + half) / (2 * half + 0.01) + rng.uniform(-0.04, 0.04)
        c = tuple(min(255, int(k * shade)) for k in (140, 74, 38)) + (255,)
        if 9 <= abs(u) <= 10.6: c = WHITE
        if -3.6 <= v <= -2.4 and abs(u) <= 6: c = WHITE
        if -5 <= v <= -1 and abs(u) <= 6 and int(u + 20) % 3 == 0: c = WHITE
        if abs(v) > half - 1: c = (62, 30, 16, 255)
        ball.putpixel((x, y), c)
item("football", ball)

def icon(draw):
    im = Image.new("RGBA", (32, 32), CLEAR); draw(ImageDraw.Draw(im)); return im

def playbook(d):  # regular play: X's, O's and a route
    d.rounded_rectangle([2, 2, 29, 29], 4, fill=(35, 110, 60, 255), outline=WHITE, width=2)
    d.ellipse([7, 20, 13, 26], outline=WHITE, width=2)
    d.line([19, 8, 25, 14], fill=(255, 90, 80, 255), width=2); d.line([25, 8, 19, 14], fill=(255, 90, 80, 255), width=2)
    d.line([10, 19, 10, 10, 15, 8], fill=(255, 215, 50, 255), width=2); d.polygon([(17, 7), (12, 5), (13, 11)], fill=(255, 215, 50, 255))

def punt(d):  # a boot
    d.polygon([(9, 4), (17, 4), (17, 17), (27, 20), (29, 26), (9, 26)], fill=BLACK, outline=WHITE)
    for x in (11, 17, 23): d.rectangle([x, 27, x + 2, 29], fill=GREY)
    d.line([12, 9, 16, 9], fill=WHITE); d.line([12, 13, 16, 13], fill=WHITE)

def uprights(d):
    gold = (255, 205, 30, 255)
    d.rectangle([6, 3, 8, 19], fill=gold); d.rectangle([23, 3, 25, 19], fill=gold)
    d.rectangle([6, 18, 25, 20], fill=gold); d.rectangle([15, 20, 17, 30], fill=gold)
    d.ellipse([12, 6, 20, 12], fill=(140, 74, 38, 255), outline=WHITE)

def qb(d):  # "QB" helmet
    d.pieslice([3, 4, 27, 30], 150, 40, fill=(255, 205, 30, 255), outline=BLACK)
    for y in (18, 22, 25): d.line([20, y, 30, y], fill=GREY, width=2)
    d.line([29, 18, 29, 26], fill=GREY, width=2); d.rectangle([12, 4, 15, 16], fill=WHITE); d.ellipse([9, 16, 14, 21], fill=BLACK)

def timeout(d):
    d.ellipse([2, 2, 29, 29], fill=(200, 45, 45, 255), outline=WHITE, width=2)
    d.rectangle([8, 10, 23, 13], fill=WHITE); d.rectangle([14, 13, 17, 24], fill=WHITE)

def flag(d):
    d.polygon([(6, 8), (20, 3), (27, 14), (22, 27), (12, 22), (3, 25)], fill=(255, 220, 20, 255), outline=(180, 140, 0, 255))
    d.line([9, 11, 20, 20], fill=(210, 170, 0, 255), width=2); d.ellipse([18, 8, 22, 12], fill=(180, 140, 0, 255))

for name, fn in (("play", playbook), ("punt", punt), ("fieldgoal", uprights), ("quarterback", qb), ("timeout", timeout), ("flag", flag)):
    item(name, icon(fn))

# ---------------------------------------------------------------- halftime show props
def prop(name, draw):
    item(name, icon(draw))

def trumpet(d):
    gold, dark = (255, 205, 60, 255), (190, 140, 20, 255)
    d.rectangle([4, 14, 22, 16], fill=gold); d.polygon([(22, 10), (29, 6), (29, 24), (22, 20)], fill=gold, outline=dark)
    d.rectangle([2, 13, 4, 17], fill=dark)
    for x in (10, 13, 16): d.rectangle([x, 10, x + 1, 14], fill=dark); d.ellipse([x - 1, 8, x + 2, 10], fill=WHITE)
    d.arc([8, 15, 20, 23], 0, 180, fill=gold, width=2)

def tuba(d):
    gold, dark = (255, 205, 60, 255), (190, 140, 20, 255)
    d.ellipse([6, 8, 22, 28], outline=gold, width=4); d.polygon([(14, 2), (30, 0), (30, 12), (16, 10)], fill=gold, outline=dark)
    d.ellipse([26, 0, 31, 12], fill=dark)
    for y in (16, 19, 22): d.rectangle([12, y, 17, y + 1], fill=dark)

def snare(d):
    red = (200, 40, 40, 255)
    d.rectangle([4, 12, 27, 24], fill=WHITE, outline=GREY); d.ellipse([4, 8, 27, 15], fill=CREAM, outline=GREY)
    d.rectangle([4, 12, 27, 13], fill=red); d.rectangle([4, 23, 27, 24], fill=red)
    for x in range(6, 27, 5): d.line([x, 14, x + 3, 22], fill=GREY)
    d.line([8, 2, 15, 10], fill=(150, 100, 60, 255), width=2); d.line([24, 2, 18, 10], fill=(150, 100, 60, 255), width=2)

def team_flag(key):
    main, dark, trim, ink, letter = TEAMS[key]
    def draw(d):
        d.rectangle([4, 1, 5, 31], fill=GREY)
        d.rectangle([6, 2, 28, 18], fill=main, outline=dark); d.rectangle([6, 17, 28, 18], fill=trim)
        for r, row in enumerate(LETTERS[letter]):
            for col, ch in enumerate(row):
                if ch == "#": d.rectangle([12 + col * 2, 5 + r * 2, 13 + col * 2, 6 + r * 2], fill=ink)
    return draw

def mic(d):
    d.rectangle([14, 12, 17, 30], fill=BLACK); d.ellipse([10, 2, 21, 13], fill=GREY, outline=BLACK)
    for y in (5, 8): d.line([12, y, 19, y], fill=BLACK)

def guitar(d):
    wood, dark = (200, 60, 40, 255), (120, 30, 20, 255)
    d.line([15, 18, 27, 2], fill=(110, 70, 40, 255), width=3); d.rectangle([25, 0, 30, 4], fill=BLACK)
    d.ellipse([3, 14, 17, 28], fill=wood, outline=dark); d.ellipse([7, 10, 19, 22], fill=wood, outline=dark)
    d.ellipse([9, 17, 13, 21], fill=BLACK); d.rectangle([6, 22, 10, 23], fill=BLACK)

prop("trumpet", trumpet); prop("tuba", tuba); prop("snare", snare); prop("mic", mic); prop("guitar", guitar)
for key in TEAMS: prop(f"flag_{key}", team_flag(key))

# the big screen on the concert stage
FONT3 = {"H": ["#.#", "#.#", "###", "#.#", "#.#"], "A": [".#.", "#.#", "###", "#.#", "#.#"], "L": ["#..", "#..", "#..", "#..", "###"],
         "F": ["###", "#..", "##.", "#..", "#.."], "T": ["###", ".#.", ".#.", ".#.", ".#."], "I": ["###", ".#.", ".#.", ".#.", "###"],
         "M": ["#.#", "###", "###", "#.#", "#.#"], "E": ["###", "#..", "##.", "#..", "###"], "S": [".##", "#..", ".#.", "..#", "##."],
         "O": ["###", "#.#", "#.#", "#.#", "###"], "W": ["#.#", "#.#", "###", "###", "#.#"]}
def pixel_text(d, text, x, y, scale, color):
    for ch in text:
        rows = FONT3.get(ch)
        if rows:
            for r, row in enumerate(rows):
                for c, v in enumerate(row):
                    if v == "#": d.rectangle([x + c * scale, y + r * scale, x + (c + 1) * scale - 1, y + (r + 1) * scale - 1], fill=color)
        x += 4 * scale

screen = Image.new("RGBA", (64, 64), CLEAR); sd = ImageDraw.Draw(screen)
sd.rectangle([0, 8, 63, 55], fill=(14, 14, 20, 255), outline=(255, 194, 14, 255))
for x in range(2, 62, 4): sd.point((x, 9), fill=WHITE); sd.point((x, 54), fill=WHITE)
pixel_text(sd, "HALFTIME", 1, 12, 2, (255, 120, 220, 255))
for key, ox in (("whizzers", 6), ("claudes", 44)):
    main, dark, trim, ink, letter = TEAMS[key]
    sd.rectangle([ox, 26, ox + 13, 39], fill=main, outline=trim)
    for r, row in enumerate(LETTERS[letter]):
        for c, ch in enumerate(row):
            if ch == "#": sd.rectangle([ox + 2 + c * 2, 28 + r * 2, ox + 3 + c * 2, 29 + r * 2], fill=ink)
screen.alpha_composite(ball.resize((16, 16), Image.NEAREST), (24, 25))
pixel_text(sd, "SHOW", 17, 43, 2, (255, 194, 14, 255))
put_png(NS + "textures/item/halftime_screen.png", screen)
put_json(NS + "models/item/halftime_screen.json", {"parent": "minecraft:item/generated", "textures": {"layer0": "lettuce:item/halftime_screen"}})
put_json(NS + "items/halftime_screen.json", {"model": {"type": "minecraft:model", "model": "lettuce:item/halftime_screen"}})

# a show drone: dark frame, four rotors and a light underneath that takes the item's dye color
def solid(c):
    im = Image.new("RGBA", (16, 16), c); return im
put_png(NS + "textures/item/drone_body.png", solid((60, 62, 68, 255)))
put_png(NS + "textures/item/drone_light.png", solid(WHITE))
def cube(a, b, tex, tint=False):
    face = {"texture": tex, "uv": [0, 0, 16, 16]}
    if tint: face["tintindex"] = 0
    return {"from": a, "to": b, "faces": {f: dict(face) for f in ("north", "south", "east", "west", "up", "down")}}
drone = [cube([6, 8, 6], [10, 9.5, 10], "#body"), cube([1, 8.5, 7.5], [15, 9.2, 8.5], "#body"), cube([7.5, 8.5, 1], [8.5, 9.2, 15], "#body")]
for x, z in ((0, 0), (12, 0), (0, 12), (12, 12)): drone.append(cube([x, 9.2, z], [x + 4, 9.5, z + 4], "#body"))
drone.append(cube([5, 4.5, 5], [11, 8, 11], "#light", True))
put_json(NS + "models/item/drone.json", {"textures": {"body": "lettuce:item/drone_body", "light": "lettuce:item/drone_light", "particle": "lettuce:item/drone_body"},
                                          "elements": drone})
put_json(NS + "items/drone.json", {"model": {"type": "minecraft:model", "model": "lettuce:item/drone",
                                             "tints": [{"type": "minecraft:dye", "default": -1}]}})

# sounds, synthesised so there's nothing borrowed in the pack
RATE = 44100
def ogg(name, samples):
    with tempfile.TemporaryDirectory() as t:
        w, o = Path(t) / "a.wav", Path(t) / "a.ogg"
        with wave.open(str(w), "wb") as f:
            f.setnchannels(1); f.setsampwidth(2); f.setframerate(RATE)
            if hasattr(samples, "astype"):  # numpy, for the long halftime tracks
                import numpy as np
                f.writeframes((np.clip(samples, -1, 1) * 30000).astype("<i2").tobytes())
            else:
                f.writeframes(b"".join(struct.pack("<h", int(max(-1, min(1, s)) * 30000)) for s in samples))
        subprocess.run(["ffmpeg", "-v", "error", "-i", str(w), "-c:a", "libvorbis", "-q:a", "4",
                        "-fflags", "+bitexact", "-flags:a", "+bitexact", "-serial_offset", "1", "-map_metadata", "-1", str(o)], check=True)
        FILES[NS + f"sounds/football/{name}.ogg"] = o.read_bytes()

def blast(seconds):
    out, phase = [], 0.0
    n = int(RATE * seconds)
    for i in range(n):
        t = i / RATE
        trill = math.sin(2 * math.pi * 28 * t)
        phase += 2 * math.pi * (2850 + 110 * trill) / RATE
        env = min(1, t / 0.012, (seconds - t) / 0.05)
        out.append(env * (0.42 + 0.14 * trill) * (math.sin(phase) + 0.25 * math.sin(2 * phase)) * 0.8)
    return out

def crowd(seconds):
    r = random.Random(11); lo = hi = 0.0; out = []
    voices = [(r.uniform(300, 900), r.uniform(0, 6.3), r.uniform(3, 7)) for _ in range(14)]
    for i in range(int(RATE * seconds)):
        t = i / RATE; n = r.uniform(-1, 1)
        lo += 0.22 * (n - lo); hi += 0.025 * (n - hi)
        swell = min(1, t / 0.35) * min(1, (seconds - t) / 1.3)
        v = sum(math.sin(2 * math.pi * f * t + p + 3 * math.sin(w * t)) for f, p, w in voices) / 14
        out.append(swell * ((lo - hi) * 1.5 + v * 0.3) * (0.9 + 0.1 * math.sin(9 * t)))
    return out

ogg("whistle", blast(0.16) + [0.0] * int(RATE * 0.07) + blast(0.55))
ogg("crowd", crowd(4.0))
import halftime_music
for show, samples in halftime_music.tracks(RATE).items():
    ogg(f"halftime_{show}", samples)
sounds = {f"football.{n}": {"sounds": [f"lettuce:football/{n}"]} for n in ("whistle", "crowd")}
for show in ("bands", "drones", "concert"):
    sounds[f"football.halftime_{show}"] = {"sounds": [{"name": f"lettuce:football/halftime_{show}", "stream": True}]}
put_json(NS + "sounds.json", sounds)
put_json("pack.mcmeta", {"pack": {"description": "Lettuce MC Football", "pack_format": 46, "supported_formats": [18, 999], "min_format": 18, "max_format": 999}})
put_png("pack.png", ball.resize((128, 128), Image.NEAREST))

z = io.BytesIO()
with zipfile.ZipFile(z, "w") as f:
    for path in sorted(FILES):
        info = zipfile.ZipInfo(path, (2020, 1, 1, 0, 0, 0)); info.compress_type = zipfile.ZIP_DEFLATED
        f.writestr(info, FILES[path])
data = z.getvalue()
name = f"football-{hashlib.sha1(data).hexdigest()[:10]}.zip"
(HERE / "dist").mkdir(exist_ok=True)
(HERE / "dist" / name).write_bytes(data)
(HERE / "dist" / "current.txt").write_text(name + "\n")
print(name, len(data))

# preview sheet (not part of the pack): front views of both uniforms and the item art
sheet = Image.new("RGBA", (146, 52), (60, 66, 74, 255))
for i, (key, (main, dark, trim, ink, letter)) in enumerate(TEAMS.items()):
    a, b = jersey(main, dark, trim, ink, letter), pants(main, GOLD if key in ("whizzers", "bulls") else CREAM)
    p = Image.new("RGBA", (16, 32), CLEAR); skin = (205, 160, 125, 255); d = ImageDraw.Draw(p)
    box(d, 4, 0, 8, 8, skin); box(d, 0, 8, 16, 12, skin); box(d, 5, 3, 2, 1, BLACK); box(d, 9, 3, 2, 1, BLACK)
    for x, flip in ((4, False), (8, True)):
        for tex, crop in ((b, (4, 20, 8, 32)), (a, (4, 20, 8, 32))):
            c = tex.crop(crop); c = c.transpose(Image.FLIP_LEFT_RIGHT) if flip else c; p.alpha_composite(c, (x, 20))
    p.alpha_composite(b.crop((20, 20, 28, 32)), (4, 8)); p.alpha_composite(a.crop((20, 20, 28, 32)), (4, 8))
    p.alpha_composite(a.crop((44, 20, 48, 32)), (0, 8)); p.alpha_composite(a.crop((44, 20, 48, 32)).transpose(Image.FLIP_LEFT_RIGHT), (12, 8))
    p.alpha_composite(a.crop((8, 8, 16, 16)), (4, 0))
    sheet.alpha_composite(p, (8 + i * 26, 4))
sheet.alpha_composite(ball, (112, 4))
sheet = sheet.resize((1168, 416), Image.NEAREST)
for i, n in enumerate(("play", "punt", "fieldgoal", "quarterback", "timeout", "flag")):
    im = Image.open(io.BytesIO(FILES[NS + f"textures/item/{n}.png"])).resize((64, 64), Image.NEAREST)
    sheet.alpha_composite(im, (30 + i * 90, 320))
sheet.save("/tmp/football-pack-preview.png")
