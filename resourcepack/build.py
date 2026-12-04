#!/usr/bin/env python3
"""Draws the football pack and writes dist/football-<hash>.zip. Needs Pillow and ffmpeg. Run from anywhere."""
import hashlib, io, json, math, random, struct, subprocess, tempfile, wave, zipfile
from pathlib import Path
from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
FILES = {}
NS = "assets/lettuce/"
WHITE, BLACK, GREY, CLEAR = (245, 245, 245, 255), (28, 28, 30, 255), (150, 155, 162, 255), (0, 0, 0, 0)
GOLD, CREAM = (255, 194, 14, 255), (255, 240, 196, 255)
# main, shade, stripe, lettering, letter
TEAMS = {"whizzers": ((30, 122, 74, 255), (8, 94, 52, 255), GOLD, CREAM, "W"),
         "claudes": ((218, 119, 86, 255), (176, 88, 60, 255), CREAM, CREAM, "C")}
LETTERS = {"W": ["#...#", "#...#", "#.#.#", "##.##", "#...#"], "C": [".####", "#....", "#....", "#....", ".####"]}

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
    put_png(NS + f"textures/entity/equipment/humanoid_leggings/{key}.png", pants(main, GOLD if key == "whizzers" else CREAM))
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

# sounds, synthesised so there's nothing borrowed in the pack
RATE = 44100
def ogg(name, samples):
    with tempfile.TemporaryDirectory() as t:
        w, o = Path(t) / "a.wav", Path(t) / "a.ogg"
        with wave.open(str(w), "wb") as f:
            f.setnchannels(1); f.setsampwidth(2); f.setframerate(RATE)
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
put_json(NS + "sounds.json", {f"football.{n}": {"sounds": [f"lettuce:football/{n}"]} for n in ("whistle", "crowd")})
put_json("pack.mcmeta", {"pack": {"description": "Lettuce MC Football", "min_format": [97, 1], "max_format": [97, 1]}})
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
sheet = Image.new("RGBA", (120, 52), (60, 66, 74, 255))
for i, (key, (main, dark, trim, ink, letter)) in enumerate(TEAMS.items()):
    a, b = jersey(main, dark, trim, ink, letter), pants(main, GOLD if key == "whizzers" else CREAM)
    p = Image.new("RGBA", (16, 32), CLEAR); skin = (205, 160, 125, 255); d = ImageDraw.Draw(p)
    box(d, 4, 0, 8, 8, skin); box(d, 0, 8, 16, 12, skin); box(d, 5, 3, 2, 1, BLACK); box(d, 9, 3, 2, 1, BLACK)
    for x, flip in ((4, False), (8, True)):
        for tex, crop in ((b, (4, 20, 8, 32)), (a, (4, 20, 8, 32))):
            c = tex.crop(crop); c = c.transpose(Image.FLIP_LEFT_RIGHT) if flip else c; p.alpha_composite(c, (x, 20))
    p.alpha_composite(b.crop((20, 20, 28, 32)), (4, 8)); p.alpha_composite(a.crop((20, 20, 28, 32)), (4, 8))
    p.alpha_composite(a.crop((44, 20, 48, 32)), (0, 8)); p.alpha_composite(a.crop((44, 20, 48, 32)).transpose(Image.FLIP_LEFT_RIGHT), (12, 8))
    p.alpha_composite(a.crop((8, 8, 16, 16)), (4, 0))
    sheet.alpha_composite(p, (8 + i * 26, 4))
sheet.alpha_composite(ball, (70, 4))
sheet = sheet.resize((960, 416), Image.NEAREST)
for i, n in enumerate(("play", "punt", "fieldgoal", "quarterback", "timeout", "flag")):
    im = Image.open(io.BytesIO(FILES[NS + f"textures/item/{n}.png"])).resize((64, 64), Image.NEAREST)
    sheet.alpha_composite(im, (30 + i * 90, 320))
sheet.save("/tmp/football-pack-preview.png")
