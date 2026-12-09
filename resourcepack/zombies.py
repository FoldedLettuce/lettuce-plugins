#!/usr/bin/env python3
"""The Zombies pack parts that need more than a recolor: a 3D model for every gun, and gunshot, reload and box sounds.

Called by modes.py when it builds the zombies pack. Needs Pillow, numpy and ffmpeg.
`python3 zombies.py preview` draws a contact sheet of every gun to /tmp/zombies-guns.png (orientation check, not part of the pack).

Models are built from boxes with the muzzle pointing north (-z), the way Minecraft shows a held item pointing away from you.
Each gun is shifted so its grip sits on the model's center, which is where the hand holds it. Guns are wooden hoes with a
custom model data string (the gun's id) and the pack's items/wooden_hoe.json swaps in the model, so players without the
pack just see a hoe. Sounds are synthesised here, nothing is borrowed from a game or a sample library."""
import colorsys, io, json, math, random
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw

RATE = 44100
MC = "assets/minecraft/"
NS = "assets/lettuce/"

# ---------------------------------------------------------------- materials
MATS = {
    "steel": ("7a828e", "metal"), "dark": ("4a4e57", "metal"), "blued": ("2f3239", "metal"), "silver": ("c2c8d1", "metal"),
    "poly": ("4d515b", "poly"), "poly2": ("676c78", "poly"), "wood": ("9a6236", "wood"), "wood2": ("6f4326", "wood"),
    "tan": ("bba273", "poly"), "olive": ("6c7a4a", "poly"), "rib": ("3c3f47", "rib"), "grip": ("3a3c43", "stipple"),
    "lens": ("3a8fd0", "lens"), "red": ("e03a3a", "glow"), "brass": ("d6b055", "metal"), "rubber": ("25262b", "poly"),
    "white": ("e3e6ea", "poly"),
}

def _hex(h):
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))

def mat_texture(name):
    """A 16x16 tile with a little noise and baked light so flat boxes don't look like flat paint."""
    if name.startswith("acc_"): base, kind = _hex(name[4:]), "glow"
    else: base, kind = _hex(MATS[name][0]), MATS[name][1]
    r = random.Random(name); im = Image.new("RGBA", (16, 16)); px = im.load()
    for y in range(16):
        for x in range(16):
            v = 1.0 + (7 - y) * 0.012            # lighter toward the top
            n = r.uniform(-1, 1)
            if kind == "metal": v += n * 0.05 + (0.05 if y % 5 == 0 else 0) + (0.03 if x % 7 == 0 else 0)
            elif kind == "poly": v += n * 0.07
            elif kind == "wood": v += math.sin(x * 1.3 + math.sin(y * 0.5) * 1.5) * 0.12 + n * 0.03
            elif kind == "rib": v += (-0.28 if y % 4 == 3 else 0.06) + n * 0.03
            elif kind == "stipple": v += (-0.25 if (x + y) % 3 == 0 else 0.04) + n * 0.03
            elif kind == "lens":
                d = math.hypot(x - 5, y - 4); v = 1.45 - d * 0.075 + n * 0.02
            elif kind == "glow": v += 0.18 - abs(7.5 - y) * 0.03 + n * 0.02
            px[x, y] = tuple(max(0, min(255, int(c * v))) for c in base) + (255,)
    return im

# ---------------------------------------------------------------- box builder
class Gun:
    """Boxes in gun space: x across (8 is the middle), y up, z along the barrel with the muzzle at 0 and the stock at the back."""
    def __init__(self, grip):
        self.boxes, self.grip = [], grip

    def box(self, x0, y0, z0, x1, y1, z1, mat):
        self.boxes.append((min(x0, x1), min(y0, y1), min(z0, z1), max(x0, x1), max(y0, y1), max(z0, z1), mat))

    def cb(self, w, y0, y1, z0, z1, mat, dx=0.0):
        """A box centred across the gun (dx moves it sideways)."""
        self.box(8 + dx - w / 2, y0, z0, 8 + dx + w / 2, y1, z1, mat)

    def slant(self, w, ytop, ybot, ztop, zbot, depth, mat, steps=3):
        """A part that leans back as it goes down (grips, magazines), stepped so it needs no rotated boxes."""
        h = (ytop - ybot) / steps
        for i in range(steps):
            z = ztop + (zbot - ztop) * (i + 0.5) / steps
            self.cb(w, ytop - h * (i + 1), ytop - h * i + 0.02, z - depth / 2, z + depth / 2, mat)

    def sights(self, zf, zr, y, mat="dark"):
        self.cb(0.5, y, y + 0.7, zf, zf + 0.6, mat)
        self.cb(1.4, y, y + 0.55, zr, zr + 0.7, mat)
        self.cb(0.5, y + 0.55, y + 0.9, zr, zr + 0.7, "blued")

    def optic(self, z0, z1, y, kind="red"):
        if kind == "scope":
            self.cb(1.5, y, y + 1.6, z0, z1, "blued")
            self.cb(1.9, y - 0.1, y + 1.7, z0 - 0.5, z0 + 0.4, "dark")
            self.cb(1.9, y - 0.1, y + 1.7, z1 - 0.4, z1 + 0.5, "dark")
            self.cb(1.3, y + 0.15, y + 1.45, z0 - 0.6, z0 - 0.5, "lens")
            self.cb(0.8, y + 1.6, y + 2.1, (z0 + z1) / 2, (z0 + z1) / 2 + 0.9, "dark")
            self.cb(0.4, y - 0.7, y, z0 + 0.8, z0 + 1.6, "dark"); self.cb(0.4, y - 0.7, y, z1 - 1.6, z1 - 0.8, "dark")
        else:  # red dot / reflex
            self.cb(1.6, y, y + 0.5, z0, z1, "dark")
            self.cb(1.6, y + 0.5, y + 1.7, z0, z0 + 0.3, "dark"); self.cb(1.6, y + 0.5, y + 1.7, z1 - 0.3, z1, "dark")
            self.cb(1.2, y + 0.55, y + 1.65, z0 + 0.3, z0 + 0.4, "lens")
            self.cb(0.3, y + 1.0, y + 1.3, z0 + 0.45, z0 + 0.55, "red")
            self.cb(1.6, y + 1.7, y + 2.0, z0, z1, "dark")

    def rail(self, z0, z1, y, mat="dark"):
        self.cb(1.2, y, y + 0.45, z0, z1, mat)
        z = z0 + 0.4
        while z < z1 - 0.3:
            self.cb(1.4, y + 0.45, y + 0.75, z, z + 0.5, mat); z += 1.0

# ---------------------------------------------------------------- archetypes
def pistol(P):
    g = Gun((6.4, 6.2))
    s, f, a = P.get("slide", "steel"), P.get("frame", "poly"), P["accent"]
    L = P.get("len", 8.6)
    g.cb(2.0, 9.6, 12.0, 0.0, L, s)
    g.cb(2.05, 9.8, 11.8, L - 2.6, L - 0.8, "dark")            # rear serrations
    g.cb(2.05, 11.2, 11.55, 1.2, L - 0.8, a)                    # color stripe
    g.cb(1.0, 10.1, 11.1, -0.9, 0.0, "blued")                   # barrel tip
    g.cb(1.8, 8.3, 9.6, 1.0, L, f)                              # frame
    g.cb(1.4, 7.4, 8.3, 2.8, 3.4, f); g.cb(1.4, 7.4, 7.9, 2.8, 5.4, f)   # trigger guard
    g.cb(0.7, 7.9, 9.2, 4.1, 4.5, "dark")                       # trigger
    mag = P.get("mag", 0)
    g.slant(1.9, 8.3, 3.2 - mag, L - 3.4, L - 1.6, 3.2, "grip", 3)
    g.cb(2.0, 2.8 - mag, 3.5 - mag, L - 2.4, L - 0.2, a)         # mag base
    g.sights(0.5, L - 1.4, 12.0)
    if P.get("optic"): g.optic(2.4, 5.8, 12.0, "red")
    if P.get("supp"): g.cb(1.5, 9.9, 11.5, -5.0, -0.9, "blued"); g.cb(1.6, 9.8, 11.6, -5.0, -4.4, "dark")
    if P.get("cyl"):                                            # revolver cylinder look
        g.cb(2.3, 8.9, 11.4, 2.0, 4.6, "silver"); g.cb(2.4, 9.8, 10.4, 2.0, 4.6, "dark")
    return g

def smg(P):
    g = Gun((12.0, 6.2))
    body, hand, a = P.get("body", "steel"), P.get("hand", "poly"), P["accent"]
    g.cb(2.4, 8.0, 11.4, 4.5, 14.0, body)                       # receiver
    g.cb(2.1, 11.4, 12.0, 4.5, 14.0, "dark")                    # top cover
    g.cb(2.5, 9.0, 11.4, 0.5, 5.2, hand)                        # shroud
    for z in (1.2, 2.2, 3.2, 4.2): g.cb(2.6, 9.6, 10.8, z, z + 0.4, "blued")   # vents
    g.cb(1.2, 9.6, 10.8, -1.2, 0.5, "blued")                    # muzzle
    g.cb(0.9, 9.9, 10.5, -1.6, -1.2, "dark")
    g.cb(2.2, 6.6, 9.0, 2.2, 5.0, hand)                         # forend
    g.slant(2.2, 8.0, 3.0, 12.0, 13.6, 2.6, "grip", 3)          # pistol grip
    g.cb(1.4, 7.0, 8.0, 8.2, 8.7, "dark"); g.cb(1.4, 7.0, 7.4, 8.2, 11.0, "dark"); g.cb(0.6, 7.4, 8.4, 9.2, 9.6, "dark")  # guard + trigger
    ml = P.get("mag", 5.0)
    if P.get("curve"): g.slant(2.0, 8.0, 8.0 - ml, 6.4, 7.8, 2.6, "rib", 4)
    else: g.cb(2.0, 8.0 - ml, 8.0, 6.2, 8.8, "rib")
    g.cb(2.1, 7.6 - ml, 8.2 - ml, 6.0, 9.0, a)
    st = P.get("stock", "wire")
    if st == "wire":
        g.cb(0.5, 9.4, 10.0, 14.0, 21.0, "steel", dx=-0.8); g.cb(0.5, 9.4, 10.0, 14.0, 21.0, "steel", dx=0.8)
        g.cb(0.5, 8.0, 9.4, 20.6, 21.2, "steel", dx=-0.8); g.cb(0.5, 8.0, 9.4, 20.6, 21.2, "steel", dx=0.8)
        g.cb(1.8, 7.8, 10.2, 21.0, 22.0, "rubber")
    elif st == "solid":
        g.cb(1.8, 7.2, 10.6, 14.0, 20.5, P.get("stockmat", "poly")); g.cb(1.9, 6.8, 11.0, 20.5, 21.5, "rubber")
    g.sights(0.0, 11.0, 12.0)
    if P.get("optic"): g.optic(6.0, 9.0, 12.0, "red")
    g.cb(2.5, 10.0, 10.5, 5.2, 13.8, a, dx=0.0)
    return g

def rifle(P):
    g = Gun((18.6, 6.4))
    body, hand, a = P.get("body", "steel"), P.get("hand", "poly"), P["accent"]
    wood = P.get("wood", False)
    lay = P.get("layout", "std")
    if lay == "bullpup":
        # barrel and handguard out front, action and stock in one block at the back, mag behind the grip
        g.cb(1.4, 9.5, 11.0, -1.8, 0.2, "dark"); g.cb(1.0, 9.7, 10.8, 0.2, 8.0, "steel")
        g.cb(2.6, 8.4, 11.4, 5.0, 14.0, hand); g.rail(5.0, 14.0, 11.4)
        g.cb(2.5, 7.2, 12.2, 14.0, 28.0, body); g.cb(2.2, 12.2, 12.8, 14.0, 28.0, "dark")
        g.cb(2.2, 6.6, 7.2, 20.0, 28.0, "dark")
        g.cb(1.9, 5.0, 11.0, 28.0, 29.0, "rubber")
        g.slant(2.0, 7.2, 2.6, 14.6, 15.0, 2.6, "grip", 3)                 # pistol grip
        g.cb(1.4, 5.8, 7.2, 11.4, 11.9, "dark"); g.cb(1.4, 5.8, 6.3, 11.4, 14.0, "dark")
        g.slant(2.0, 7.2, 1.0, 20.0, 21.2, 2.6, "rib", 4); g.cb(2.1, 0.7, 1.3, 19.8, 22.4, a)
        g.cb(2.0, 8.4, 9.8, 9.0, 12.6, a)                                  # foregrip
        g.optic(15.0, 19.4, 13.0, P.get("optic", "red"))
        return g
    # standard layout
    g.cb(1.6, 9.2, 10.8, -2.4, 0.4, "dark"); g.cb(1.9, 9.0, 11.0, -0.6, 0.0, "blued")     # flash hider
    for z in (-2.0, -1.2, -0.4): g.cb(1.9, 9.6, 10.4, z, z + 0.3, "blued")
    g.cb(1.0, 9.5, 10.5, 0.4, 9.0, "steel")                                                 # barrel
    g.cb(2.5, 8.4, 11.2, 5.5, 15.0, "wood2" if wood else hand)                              # handguard
    if not wood: g.rail(5.5, 15.0, 11.2)
    for z in (7.0, 8.6, 10.2): g.cb(2.7, 9.4, 10.2, z, z + 0.5, "blued")                    # vents
    g.cb(2.4, 8.4, 11.8, 15.0, 23.0, body)                                                   # upper
    g.cb(2.3, 6.6, 8.4, 15.0, 22.0, "dark")                                                  # lower
    g.box(10.0, 9.4, 17.0, 10.6, 10.2, 19.0, "silver")                                       # ejection port cover
    g.cb(0.7, 8.8, 9.4, 15.6, 17.4, "silver", dx=1.25)                                       # charging handle
    g.slant(2.0, 6.6, 2.0, 19.8, 21.2, 2.6, "grip", 3)                                       # pistol grip
    g.cb(1.4, 5.3, 6.6, 17.4, 17.9, "dark"); g.cb(1.4, 5.3, 5.8, 17.4, 19.6, "dark"); g.cb(0.6, 5.8, 7.0, 18.4, 18.8, "dark")
    ml = P.get("mag", 5.4)
    if P.get("curve", True): g.slant(2.0, 6.6, 6.6 - ml, 15.4, 17.4, 2.8, "rib", 4)
    else: g.cb(2.0, 6.6 - ml, 6.6, 14.0, 16.8, "rib")
    g.cb(2.1, 6.2 - ml, 6.8 - ml, 15.0 if P.get("curve", True) else 13.8, 18.2 if P.get("curve", True) else 17.0, a)
    if wood:
        g.slant(2.0, 10.8, 6.0, 23.0, 30.0, 3.0, "wood", 4)
        g.cb(2.0, 6.0, 11.0, 29.6, 30.6, "rubber")
    else:
        g.cb(1.8, 8.2, 11.2, 23.0, 30.0, P.get("stockmat", "poly")); g.cb(1.5, 6.8, 8.2, 25.0, 30.0, P.get("stockmat", "poly"))
        g.cb(1.9, 6.6, 11.4, 30.0, 31.0, "rubber")
    o = P.get("optic")
    if o: g.optic(16.0, 19.6 if o == "red" else 21.0, 11.8, o)
    else: g.sights(1.0, 17.0, 11.8)
    g.cb(2.55, 10.6, 11.0, 15.0, 22.6, a)
    if P.get("heavy"): g.cb(2.6, 8.2, 8.9, 5.5, 15.0, a); g.cb(1.6, 5.6, 8.4, 9.5, 11.0, "dark")   # underbarrel grip
    return g

def shotgun(P):
    g = Gun((19.0, 6.2))
    kind, a = P["style"], P["accent"]
    wood = P.get("wood", "wood")
    if kind == "double":
        g.cb(1.2, 9.6, 10.9, 0.0, 15.0, "steel", dx=-0.65); g.cb(1.2, 9.6, 10.9, 0.0, 15.0, "steel", dx=0.65)
        g.cb(2.6, 10.9, 11.3, 0.0, 15.0, "dark")                               # rib
        g.cb(2.6, 8.4, 9.6, 0.0, 15.0, "steel")
        g.cb(2.6, 7.6, 9.4, 4.0, 11.0, wood)                                    # fore-end
        g.cb(2.8, 8.0, 11.4, 15.0, 20.0, "silver")                              # action
        g.cb(0.7, 11.4, 12.1, 18.4, 19.0, "silver", dx=-0.4); g.cb(0.7, 11.4, 12.1, 18.4, 19.0, "silver", dx=0.4)  # hammers
        g.slant(2.1, 11.2, 6.0, 20.0, 29.0, 3.2, wood, 5)
        g.cb(2.2, 6.0, 11.4, 28.6, 29.6, "rubber")
        g.cb(1.4, 6.8, 8.0, 19.0, 19.5, "dark"); g.cb(1.4, 6.8, 7.3, 19.0, 21.4, "dark"); g.cb(0.5, 7.3, 8.4, 20.0, 20.4, "dark")
        g.cb(0.5, 10.9, 11.4, 0.2, 0.6, a)
        return g
    g.cb(1.2, 10.0, 11.2, -0.4, 15.0, "steel")                                   # barrel
    g.cb(1.6, 9.2, 10.0, -0.4, 14.0, "dark" if kind != "pump" else "steel")      # magazine tube
    g.cb(0.8, 11.2, 11.7, -0.4, 0.2, a)
    if kind == "pump":
        g.cb(2.5, 7.8, 9.6, 5.0, 11.0, wood)
        for z in (5.8, 6.8, 7.8, 8.8, 9.8): g.cb(2.6, 8.0, 8.4, z, z + 0.3, "blued")
    else:
        g.cb(2.4, 8.2, 9.6, 4.0, 12.0, P.get("hand", "poly"))
    g.cb(2.6, 8.4, 11.8, 14.0, 22.0, "dark" if kind != "pump" else "steel")     # receiver
    g.cb(2.2, 11.8, 12.2, 14.0, 22.0, "blued")
    g.box(10.0, 9.4, 17.0, 10.6, 10.4, 19.5, "silver")
    g.cb(1.4, 6.8, 8.4, 19.0, 19.5, "dark"); g.cb(1.4, 6.8, 7.3, 19.0, 21.6, "dark"); g.cb(0.5, 7.3, 8.6, 20.0, 20.4, "dark")
    if kind == "auto":
        g.cb(2.0, 4.0, 8.4, 14.4, 17.4, P.get("drum", "rib")); g.cb(2.2, 3.4, 4.2, 14.2, 17.6, a)
        if P.get("drumshape"): g.cb(3.4, 4.0, 8.4, 14.0, 17.8, "rib"); g.cb(3.6, 3.4, 4.2, 13.8, 18.0, a)
    elif kind == "semi":
        g.cb(2.0, 5.6, 8.4, 15.0, 17.6, "rib"); g.cb(2.1, 5.2, 5.8, 14.8, 17.8, a)
    stock = P.get("stockmat", wood if kind == "pump" else "poly")
    g.slant(2.1, 11.4, 6.2, 22.0, 29.0, 3.0, stock, 4)
    g.cb(2.2, 6.2, 11.6, 29.0, 30.0, "rubber")
    g.sights(0.2, 17.0, 12.2)
    return g

def lmg(P):
    g = Gun((19.5, 6.6))
    a = P["accent"]
    g.cb(1.8, 9.2, 11.0, -2.6, 0.2, "dark")
    g.cb(1.0, 9.6, 10.6, 0.2, 14.0, "steel")
    g.cb(2.8, 8.6, 11.4, 1.5, 13.0, "poly")                                       # heat shield
    for z in (2.2, 3.4, 4.6, 5.8, 7.0, 8.2, 9.4, 10.6): g.cb(2.9, 9.4, 10.4, z, z + 0.5, "blued")
    g.cb(2.9, 8.4, 11.6, 14.0, 24.0, "steel")                                     # receiver
    g.cb(2.5, 11.6, 12.4, 14.0, 24.0, "dark")                                     # top cover
    g.cb(0.9, 12.4, 14.0, 17.0, 17.6, "dark"); g.cb(0.9, 13.4, 14.0, 17.0, 21.0, "dark")      # carry handle
    g.cb(0.9, 12.4, 14.0, 20.4, 21.0, "dark")
    g.box(10.2, 9.6, 18.0, 10.9, 10.6, 20.5, "silver")
    g.slant(2.2, 8.4, 3.0, 20.4, 21.6, 2.8, "grip", 3)                            # grip
    g.cb(1.4, 6.8, 8.4, 17.6, 18.1, "dark"); g.cb(1.4, 6.8, 7.4, 17.6, 19.8, "dark")
    if P.get("drum"):
        g.cb(4.2, 2.6, 8.4, 15.0, 20.0, "rib"); g.cb(4.4, 2.2, 3.0, 14.8, 20.2, a); g.cb(4.4, 7.8, 8.4, 14.8, 20.2, a)
    else:
        g.cb(3.4, 2.0, 8.4, 14.8, 19.0, "rib"); g.cb(3.6, 1.6, 2.4, 14.6, 19.2, a)
    g.cb(0.5, 6.0, 8.6, 4.0, 4.4, "steel", dx=-0.8); g.cb(0.5, 6.0, 8.6, 4.0, 4.4, "steel", dx=0.8)   # folded bipod
    g.cb(0.5, 5.6, 6.2, 3.8, 4.6, "dark", dx=-0.8); g.cb(0.5, 5.6, 6.2, 3.8, 4.6, "dark", dx=0.8)
    g.cb(2.0, 7.2, 11.4, 24.0, 31.0, P.get("stockmat", "poly")); g.cb(2.1, 6.4, 11.8, 31.0, 32.0, "rubber")
    g.cb(2.4, 7.0, 8.0, 24.0, 30.0, "dark")
    g.sights(0.0, 22.0, 12.4)
    g.cb(2.95, 10.4, 10.8, 14.0, 23.6, a)
    return g

def sniper(P):
    g = Gun((19.0, 6.4))
    a = P["accent"]
    wood = P.get("wood", False)
    g.cb(1.6, 9.2, 11.0, -3.0, 0.0, "dark")
    g.cb(1.9, 9.0, 11.2, -2.6, -1.8, "blued"); g.cb(1.9, 9.0, 11.2, -1.4, -0.8, "blued")
    g.cb(1.0, 9.6, 10.6, 0.0, 17.0, "steel")                                       # barrel
    g.cb(1.6, 9.0, 11.2, 8.0, 17.0, "wood2" if wood else "poly")                   # forend
    g.cb(2.2, 8.4, 11.6, 17.0, 25.0, P.get("body", "steel"))                        # receiver
    g.cb(2.0, 11.6, 12.0, 17.0, 25.0, "dark")
    g.box(10.0, 9.8, 20.0, 11.8, 10.4, 21.0, "silver"); g.box(11.8, 9.5, 20.2, 12.6, 10.7, 21.0, "silver")   # bolt handle and knob
    mag = P.get("mag", 0)
    if mag: g.cb(1.8, 6.6 - mag, 8.4, 19.0, 21.4, "rib"); g.cb(1.9, 6.2 - mag, 6.8 - mag, 18.8, 21.6, a)
    g.cb(1.4, 6.8, 8.4, 24.6, 25.1, "dark"); g.cb(1.4, 6.8, 7.3, 22.2, 25.1, "dark"); g.cb(0.5, 7.3, 8.6, 23.4, 23.8, "dark")
    g.slant(2.2, 8.4, 3.4, 24.0, 25.4, 2.8, "wood" if wood else "grip", 3)
    g.cb(2.2, 6.6, 11.6, 25.0, 33.0, "wood" if wood else P.get("stockmat", "poly")); g.cb(1.6, 11.6, 12.4, 28.0, 33.0, "wood" if wood else "poly")
    g.cb(2.3, 6.2, 11.8, 33.0, 34.0, "rubber")
    g.cb(0.5, 5.6, 9.0, 11.0, 11.4, "steel", dx=-0.9); g.cb(0.5, 5.6, 9.0, 11.0, 11.4, "steel", dx=0.9)   # bipod
    sc = P.get("scope", True)
    if sc: g.optic(18.0, 26.0, 12.0, "scope")
    else: g.sights(0.0, 22.0, 12.0)
    g.cb(2.25, 10.8, 11.2, 17.0, 24.8, a)
    return g

def launcher(P):
    g = Gun((14.0, 6.6))
    a = P["accent"]
    if P.get("style") == "cell":
        g.cb(2.2, 9.2, 11.4, -1.0, 12.0, "dark")                                   # rail barrel
        g.cb(1.2, 9.6, 11.0, -3.0, -1.0, "steel")
        g.cb(3.4, 8.2, 11.8, 4.0, 14.0, "steel")                                    # body
        g.cb(3.0, 8.6, 11.4, 6.0, 12.0, a)                                          # the cell
        g.cb(3.5, 8.4, 11.6, 6.0, 6.5, "dark"); g.cb(3.5, 8.4, 11.6, 11.5, 12.0, "dark")
        g.cb(3.0, 11.8, 12.6, 4.0, 14.0, "dark")
        g.cb(2.6, 8.0, 12.2, 14.0, 22.0, "poly"); g.cb(2.7, 7.4, 12.6, 22.0, 23.0, "rubber")
        g.slant(2.2, 8.2, 3.4, 15.0, 16.2, 2.8, "grip", 3)
        g.cb(2.0, 5.6, 8.4, 8.0, 10.0, "poly"); g.cb(1.4, 6.4, 8.2, 7.4, 7.8, "dark")
        g.optic(9.0, 12.6, 12.6, "red")
        return g
    g.cb(3.0, 9.0, 12.2, 0.0, 22.0, "olive")                                      # the tube
    g.cb(3.9, 8.6, 12.6, 0.0, 1.6, "dark"); g.cb(3.9, 8.6, 12.6, 20.8, 22.4, "dark")
    for z in (6.0, 10.0, 14.0): g.cb(3.3, 8.8, 12.4, z, z + 0.7, "tan")
    g.cb(2.2, 10.0, 11.4, -2.4, 0.0, "red")                                       # warhead nose
    g.cb(1.4, 10.4, 11.0, -3.4, -2.4, "silver")
    g.cb(3.1, 12.2, 12.9, 4.0, 18.0, "dark")
    g.cb(0.8, 12.9, 13.9, 7.0, 7.6, "dark"); g.cb(0.8, 13.9, 14.3, 7.0, 9.4, "dark")
    g.slant(2.2, 9.0, 3.6, 13.0, 14.4, 2.8, "grip", 3)
    g.cb(1.4, 6.6, 9.0, 10.8, 11.3, "dark"); g.cb(1.4, 6.6, 7.2, 10.8, 13.0, "dark")
    g.cb(2.0, 5.2, 9.0, 5.0, 6.6, "poly"); g.cb(2.1, 5.0, 5.6, 4.8, 6.8, a)
    g.cb(2.2, 7.0, 10.0, 22.4, 24.0, "rubber")
    g.cb(3.1, 10.2, 10.8, 0.0, 22.0, a)
    return g

# ---------------------------------------------------------------- the roster, one entry per gun id (see Gun.java)
def _acc(h): return "acc_" + h

SPECS = {
    "mr6": (pistol, dict(accent=_acc("d9a83a"), slide="silver", frame="poly", len=9.2, cyl=True, mag=0.4)),
    "rk5": (pistol, dict(accent=_acc("f08a24"), slide="tan", frame="poly2", len=8.0, mag=0.0)),
    "lcar9": (pistol, dict(accent=_acc("3fd0e0"), slide="dark", frame="poly", len=9.4, optic=True, mag=1.6)),

    "kuda": (smg, dict(accent=_acc("e86a1f"), mag=5.4, stock="wire")),
    "vmp": (smg, dict(accent=_acc("3fd0e0"), mag=5.0, curve=True, stock="solid", optic=True)),
    "weevil": (smg, dict(accent=_acc("b4e82a"), mag=4.4, stock="none", body="dark", hand="tan")),
    "vesper": (smg, dict(accent=_acc("e83a6a"), mag=5.4, stock="wire", body="poly2", optic=True)),
    "pharo": (smg, dict(accent=_acc("a24ae8"), mag=5.0, curve=True, stock="solid", stockmat="poly2")),
    "razorback": (smg, dict(accent=_acc("d83a2a"), mag=6.4, stock="solid", body="dark", hand="olive")),
    "mp40": (smg, dict(accent=_acc("9a7a3a"), mag=6.4, stock="solid", stockmat="wood", body="dark", hand="dark")),

    "kn44": (rifle, dict(accent=_acc("e8a21f"), optic="red", curve=True, mag=5.6)),
    "xr2": (rifle, dict(accent=_acc("3fe0a0"), optic="scope", curve=True, mag=6.4, hand="poly2")),
    "hvk30": (rifle, dict(accent=_acc("e83a3a"), heavy=True, optic="red", mag=5.0)),
    "icr1": (rifle, dict(accent=_acc("4aa0e8"), body="poly2", hand="steel", curve=False, mag=5.0, optic="red")),
    "manowar": (rifle, dict(accent=_acc("d8d03a"), heavy=True, body="dark", hand="olive", curve=False, mag=5.8, optic="scope")),
    "sheiva": (rifle, dict(layout="bullpup", accent=_acc("e8542a"), optic="red", body="poly", hand="steel")),
    "m8a7": (rifle, dict(layout="bullpup", accent=_acc("2ae8c8"), optic="scope", body="olive", hand="dark")),
    "galil": (rifle, dict(accent=_acc("c9a24a"), wood=True, curve=True, mag=6.0, body="dark")),

    "krm262": (shotgun, dict(style="pump", accent=_acc("e8832a"), wood="wood2")),
    "brecci": (shotgun, dict(style="semi", accent=_acc("e8d02a"), hand="poly2")),
    "haymaker": (shotgun, dict(style="auto", accent=_acc("e83a3a"), drumshape=True, hand="olive")),
    "argus": (shotgun, dict(style="auto", accent=_acc("3fd0e0"), drum="rib", hand="poly")),
    "olympia": (shotgun, dict(style="double", accent=_acc("c9a24a"), wood="wood")),

    "brm": (lmg, dict(accent=_acc("e8a21f"), drum=False)),
    "dingo": (lmg, dict(accent=_acc("2ae88a"), drum=True, stockmat="poly2")),
    "gorgon": (lmg, dict(accent=_acc("c83ae8"), drum=True)),
    "dredge": (lmg, dict(accent=_acc("e83a3a"), drum=False, stockmat="olive")),

    "drakon": (sniper, dict(accent=_acc("3fe0d0"), mag=3.4, body="dark")),
    "locus": (sniper, dict(accent=_acc("e8e83a"), body="steel", stockmat="olive")),
    "p06": (sniper, dict(accent=_acc("e83a3a"), body="dark", stockmat="poly2")),
    "svg100": (sniper, dict(accent=_acc("e8832a"), wood=True, mag=2.8, body="dark")),
    "m14": (sniper, dict(accent=_acc("c9a24a"), wood=True, scope=False, mag=3.4, body="dark")),

    "xm53": (launcher, dict(accent=_acc("e8832a"))),
    "blackcell": (launcher, dict(style="cell", accent=_acc("3fe8e0"))),
}

ORDER = list(SPECS)

def build_gun(gid):
    fn, params = SPECS[gid]
    return fn(params)

# ---------------------------------------------------------------- model json
def _bounds(g):
    return (min(b[0] for b in g.boxes), min(b[1] for b in g.boxes), min(b[2] for b in g.boxes),
            max(b[3] for b in g.boxes), max(b[4] for b in g.boxes), max(b[5] for b in g.boxes))

def _rot(v, rx, ry, rz):
    """Minecraft's display rotation: z first, then y, then x."""
    x, y, z = v
    c, s = math.cos(math.radians(rz)), math.sin(math.radians(rz)); x, y = x * c - y * s, x * s + y * c
    c, s = math.cos(math.radians(ry)), math.sin(math.radians(ry)); x, z = x * c + z * s, -x * s + z * c
    c, s = math.cos(math.radians(rx)), math.sin(math.radians(rx)); y, z = y * c - z * s, y * s + z * c
    return x, y, z

def model_json(gid):
    g = build_gun(gid)
    x0, y0, z0, x1, y1, z1 = _bounds(g)
    gz, gy = g.grip
    mats = sorted({b[6] for b in g.boxes})
    dx, dy, dz = 0.0, 8 - gy, 8 - gz                                   # the grip goes to the middle of the model
    els = []
    for (a0, b0, c0, a1, b1, c1, m) in g.boxes:
        els.append({"from": [round(a0 + dx, 3), round(b0 + dy, 3), round(c0 + dz, 3)],
                    "to": [round(a1 + dx, 3), round(b1 + dy, 3), round(c1 + dz, 3)],
                    "faces": {f: {"texture": "#" + m, "uv": [0, 0, 16, 16]} for f in ("north", "south", "east", "west", "up", "down")}})
    length = z1 - z0
    # first person leans a little so the barrel points at the crosshair, third person lays the gun along the arm
    fp = max(0.38, 0.8 - 0.012 * length)
    gui = min(1.7, 14.0 / (0.94 * length + 0.34 * (x1 - x0) + 1e-6))
    # center the gun in its slot
    cx = ((z0 + z1) / 2 - gz); cy = ((y0 + y1) / 2 - gy)
    c = _rot((0, cy, cx + 0.0), 20, -70, 0)
    gui_t = [round(-c[0] * gui, 2), round(-c[1] * gui, 2), 0]
    disp = {
        "gui": {"rotation": [20, -70, 0], "translation": gui_t, "scale": [round(gui, 3)] * 3},
        "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [round(fp * 0.6, 3)] * 3},
        "fixed": {"rotation": [0, -90, 0], "translation": [0, 0, 0], "scale": [round(min(1.1, 9.0 / length), 3)] * 3},
        "head": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [round(fp, 3)] * 3},
        "firstperson_righthand": {"rotation": [0, 6, 0], "translation": [1, 1.5, 1], "scale": [round(fp, 3)] * 3},
        "firstperson_lefthand": {"rotation": [0, -6, 0], "translation": [-1, 1.5, 1], "scale": [round(fp, 3)] * 3},
        "thirdperson_righthand": {"rotation": [90, 0, 0], "translation": [0, 0.5, 0], "scale": [round(min(0.9, fp + 0.1), 3)] * 3},
        "thirdperson_lefthand": {"rotation": [90, 0, 0], "translation": [0, 0.5, 0], "scale": [round(min(0.9, fp + 0.1), 3)] * 3},
    }
    tex = {"m_" + m: f"lettuce:item/zm/{m}" for m in mats}
    tex["particle"] = f"lettuce:item/zm/{mats[0]}"
    for e in els:
        for f in e["faces"].values(): f["texture"] = "#m_" + f["texture"][1:]
    return {"textures": tex, "gui_light": "side", "elements": els, "display": disp}, mats

def build_models(files, png):
    used, defs = set(), []
    for gid in ORDER:
        model, mats = model_json(gid)
        used |= set(mats)
        files[NS + f"models/zm/{gid}.json"] = json.dumps(model, sort_keys=True).encode()
        defs.append({"when": gid, "model": {"type": "minecraft:model", "model": f"lettuce:zm/{gid}"}})
    for m in sorted(used): png(NS + f"textures/item/zm/{m}.png", mat_texture(m))
    # every gun is a wooden hoe with its id as the first custom model data string, anything else keeps the vanilla hoe
    files[MC + "items/wooden_hoe.json"] = json.dumps({"model": {
        "type": "minecraft:select", "property": "minecraft:custom_model_data", "index": 0, "cases": defs,
        "fallback": {"type": "minecraft:model", "model": "minecraft:item/wooden_hoe"}}}, sort_keys=True).encode()

# ---------------------------------------------------------------- preview (not part of the pack)
def _tint(name):
    im = mat_texture(name); a = np.asarray(im, dtype=float)[:, :, :3].mean(axis=(0, 1))
    return a

def render(gid, size=320, rot=(20, -70, 0), span=None):
    """Rough orthographic render of a gun the way the GUI shows it, to check shape and which way the barrel points."""
    g = build_gun(gid)
    x0, y0, z0, x1, y1, z1 = _bounds(g)
    gz, gy = g.grip
    faces = []
    light = np.array([-0.35, 0.8, 0.5]); light /= np.linalg.norm(light)
    for (a0, b0, c0, a1, b1, c1, m) in g.boxes:
        col = _tint(m)
        P = lambda x, y, z: _rot((x - 8, y - gy, z - gz), *rot)
        v = {(i, j, k): P((a0, a1)[i], (b0, b1)[j], (c0, c1)[k]) for i in (0, 1) for j in (0, 1) for k in (0, 1)}
        quads = [((0, 0, 0), (0, 1, 0), (0, 1, 1), (0, 0, 1), (-1, 0, 0)), ((1, 0, 0), (1, 1, 0), (1, 1, 1), (1, 0, 1), (1, 0, 0)),
                 ((0, 0, 0), (1, 0, 0), (1, 0, 1), (0, 0, 1), (0, -1, 0)), ((0, 1, 0), (1, 1, 0), (1, 1, 1), (0, 1, 1), (0, 1, 0)),
                 ((0, 0, 0), (1, 0, 0), (1, 1, 0), (0, 1, 0), (0, 0, -1)), ((0, 0, 1), (1, 0, 1), (1, 1, 1), (0, 1, 1), (0, 0, 1))]
        for q in quads:
            n = np.array(_rot(q[4], *rot))
            if n[2] <= 0: continue
            pts = [v[k] for k in q[:4]]
            depth = sum(p[2] for p in pts) / 4
            shade = 0.62 + 0.55 * max(0.0, float(n @ light))
            faces.append((depth, pts, tuple(int(min(255, c * shade)) for c in col)))
    faces.sort(key=lambda f: f[0])
    span = span or max(z1 - z0, y1 - y0) * 1.1
    s = size / span
    im = Image.new("RGB", (size, size), (58, 62, 70)); d = ImageDraw.Draw(im)
    for _, pts, col in faces:
        d.polygon([(size / 2 + p[0] * s, size / 2 - p[1] * s) for p in pts], fill=col, outline=tuple(max(0, c - 40) for c in col))
    return im

def contact_sheet(path="/tmp/zombies-guns.png", ids=None, cols=6, size=240):
    ids = ids or ORDER
    rows = (len(ids) + cols - 1) // cols
    sheet = Image.new("RGB", (cols * size, rows * size), (58, 62, 70)); d = ImageDraw.Draw(sheet)
    for i, gid in enumerate(ids):
        sheet.paste(render(gid, size, span=36), ((i % cols) * size, (i // cols) * size))
        d.text(((i % cols) * size + 6, (i // cols) * size + 4), gid, fill=(255, 255, 255))
    sheet.save(path)

# ================================================================ sounds
def _filt(x, lo=None, hi=None):
    n = len(x); X = np.fft.rfft(x); f = np.fft.rfftfreq(n, 1 / RATE) + 1e-9
    if hi: X = X / (1 + (f / hi) ** 4)
    if lo: X = X * ((f / lo) ** 4 / (1 + (f / lo) ** 4))
    return np.fft.irfft(X, n)

def _norm(x, peak=0.9):
    x = np.tanh(x * 1.4) / np.tanh(1.4)
    m = np.max(np.abs(x)) + 1e-9
    x = x * (peak / m)
    fade = int(RATE * 0.02); x[-fade:] *= np.linspace(1, 0, fade)
    return x

def shot(seed, f0=100, boom=1.0, crack=1.0, tail=0.3, tail_len=0.5, echoes=(), lp=9000, dur=0.9, hiss=0.0):
    n = int(RATE * dur); t = np.arange(n) / RATE; r = np.random.default_rng(seed)
    nz = lambda: r.uniform(-1, 1, n)
    crack_s = _filt(nz(), lo=1800, hi=lp) * np.exp(-t * 380) * 1.6 * crack
    snap = _filt(nz(), lo=600, hi=5000) * np.exp(-t * 90) * 0.9 * crack
    mid = _filt(nz(), lo=200, hi=2500) * np.exp(-t * 38) * 1.0 * boom
    rumble = _filt(nz(), lo=30, hi=240) * np.exp(-t * 11) * 3.0 * boom
    phase = 2 * np.pi * f0 * (0.45 * t + 1.1 * (1 - np.exp(-28 * t)) / 28)
    thump = np.sin(phase) * np.exp(-t * 15) * 1.2 * boom
    x = crack_s + snap + mid + rumble + thump
    gate = 1 - np.exp(-t * 400)                                                # pre-delay so the tail doesn't smear the crack
    tail_s = _filt(nz(), lo=90, hi=1600) * np.exp(-t * (4.0 / tail_len)) * gate * tail * 2.4
    x = x + tail_s
    if hiss: x = x + _filt(nz(), lo=2500, hi=9000) * np.exp(-t * 20) * hiss
    dry = x.copy()
    for delay, gain in echoes:
        k = int(RATE * delay); e = _filt(dry, hi=2200) * gain
        x[k:] += e[:n - k]
    return _norm(x)

def _put(buf, t0, sig, gain=1.0):
    i = int(RATE * t0)
    if i >= len(buf): return
    m = min(len(sig), len(buf) - i); buf[i:i + m] += sig[:m] * gain

def click(seed, f=3200, dur=0.05, tone=0.0, ping=4800):
    r = np.random.default_rng(seed); n = int(RATE * dur); t = np.arange(n) / RATE
    x = _filt(r.uniform(-1, 1, n), lo=f * 0.5, hi=f * 1.8) * np.exp(-t * 130) * 1.4
    if tone: x = x + np.sin(2 * np.pi * ping * t) * np.exp(-t * 110) * tone
    return x

def thud(f=110, dur=0.12, g=1.0):
    t = np.arange(int(RATE * dur)) / RATE
    return np.sin(2 * np.pi * f * (0.6 + 0.8 * np.exp(-t * 45)) * t) * np.exp(-t * 32) * g

def clack(seed, f=2600, heavy=False):
    x = click(seed, f, 0.06, 0.35)
    th = thud(120 if heavy else 200, 0.1, 0.9 if heavy else 0.5)
    out = np.zeros(max(len(x), len(th)))
    out[:len(x)] += x
    out[:len(th)] += th
    return out

def rattle(seed, count=5, span=0.12):
    r = random.Random(seed); out = np.zeros(int(RATE * (span + 0.08)))
    for i in range(count):
        _put(out, r.uniform(0, span), click(seed * 10 + i, r.uniform(2400, 4200), 0.03, 0.2), r.uniform(0.3, 0.7))
    return out

def scrape(seed, dur=0.25, lo=800, hi=3800):
    r = np.random.default_rng(seed); n = int(RATE * dur); t = np.arange(n) / RATE
    env = np.sin(np.pi * np.clip(t / dur, 0, 1)) ** 1.5
    return _filt(r.uniform(-1, 1, n), lo=lo, hi=hi) * env * 0.8

def sequence(total, events):
    buf = np.zeros(int(RATE * total))
    for t0, sig, g in events: _put(buf, t0, sig, g)
    return _norm(buf, 0.8)

def reload_sound(kind):
    s = 11
    mag_out = lambda: [(0.0, click(s + 1, 2400, 0.05, 0.3), 0.7), (0.06, rattle(s + 2, 4, 0.1), 0.6), (0.12, scrape(s + 3, 0.18), 0.35)]
    def at(t, evs): return [(t + a, b, c) for a, b, c in evs]
    if kind == "pistol":
        ev = at(0.25, mag_out()) + [(1.0, clack(s + 4, 2200), 1.0), (1.05, thud(90, 0.12, 0.5), 0.7), (1.38, clack(s + 5, 3000), 0.9), (1.44, click(s + 6, 4200, 0.04, 0.3), 0.6)]
        return sequence(1.65, ev)
    if kind == "smg":
        ev = at(0.3, mag_out()) + [(1.05, clack(s + 4, 2000, True), 1.0), (1.12, rattle(s + 7, 4, 0.08), 0.5),
                                   (1.5, clack(s + 5, 3200), 0.9), (1.58, click(s + 6, 4400, 0.04, 0.3), 0.6)]
        return sequence(1.85, ev)
    if kind == "ar":
        ev = at(0.4, mag_out()) + [(1.15, clack(s + 4, 1900, True), 1.1), (1.22, rattle(s + 7, 5, 0.1), 0.5),
                                   (1.6, click(s + 8, 2400, 0.06, 0.3), 0.8), (1.7, scrape(s + 9, 0.16, 1200, 3600), 0.45),
                                   (1.82, clack(s + 5, 3400, True), 1.0), (1.9, click(s + 6, 4600, 0.04, 0.3), 0.6)]
        return sequence(2.15, ev)
    if kind == "shotgun":
        ev = []
        for i, t0 in enumerate((0.35, 0.7, 1.05, 1.4)):
            ev += [(t0, click(s + 20 + i, 1800, 0.07, 0.2), 0.7), (t0 + 0.04, thud(160, 0.1, 0.6), 0.6)]
        ev += [(1.85, scrape(s + 30, 0.14, 700, 3000), 0.6), (1.95, clack(s + 31, 2000, True), 1.0), (2.18, clack(s + 32, 2600, True), 1.0)]
        return sequence(2.5, ev)
    if kind == "lmg":
        ev = [(0.5, clack(s + 40, 1500, True), 1.0), (0.6, scrape(s + 41, 0.3, 500, 2500), 0.5),
              (1.3, rattle(s + 42, 9, 0.35), 0.8), (1.9, scrape(s + 43, 0.25, 600, 2600), 0.5),
              (2.35, clack(s + 44, 1400, True), 1.2), (2.42, thud(70, 0.2, 1.0), 0.9),
              (3.2, clack(s + 45, 1500, True), 1.0), (3.3, thud(90, 0.14, 0.7), 0.7),
              (4.0, click(s + 46, 2200, 0.06, 0.3), 0.9), (4.1, scrape(s + 47, 0.2, 1000, 3400), 0.45), (4.3, clack(s + 48, 3000, True), 1.1)]
        return sequence(4.7, ev)
    if kind == "sniper":
        ev = at(0.4, mag_out()) + [(1.25, clack(s + 4, 2000, True), 1.0), (1.32, thud(90, 0.12, 0.5), 0.6),
                                   (1.9, click(s + 50, 2600, 0.05, 0.3), 0.8), (1.98, scrape(s + 51, 0.18, 900, 3000), 0.5),
                                   (2.2, clack(s + 52, 3000, True), 1.0), (2.28, rattle(s + 53, 3, 0.05), 0.5), (2.5, clack(s + 54, 2400, True), 0.9)]
        return sequence(2.8, ev)
    # launcher
    ev = [(0.3, clack(s + 60, 1800, True), 1.0), (0.38, scrape(s + 61, 0.3, 400, 2200), 0.5),
          (1.1, scrape(s + 62, 0.5, 300, 2600), 0.7), (1.2, rattle(s + 63, 5, 0.3), 0.6),
          (1.85, thud(70, 0.2, 1.0), 1.0), (1.9, clack(s + 64, 1500, True), 1.1), (2.0, scrape(s + 65, 0.3, 500, 2400), 0.5),
          (2.55, clack(s + 66, 1700, True), 1.0), (2.8, click(s + 67, 2400, 0.05, 0.3), 0.8)]
    return sequence(3.1, ev)

def pump_action(seed):
    """The rack after a pump or bolt shot: slide back, slide forward."""
    return [(0.0, scrape(seed, 0.12, 700, 3000), 0.5), (0.1, clack(seed + 1, 2000, True), 0.9),
            (0.3, scrape(seed + 2, 0.1, 800, 3200), 0.5), (0.38, clack(seed + 3, 2600, True), 1.0)]

def with_rack(base, at_t, evs, total):
    out = np.zeros(int(RATE * total)); _put(out, 0, base)
    for t0, sig, g in evs: _put(out, at_t + t0, sig, g * 0.6)
    return _norm(out, 0.92)

def whoosh(seed, dur=0.9, lo=400, hi=3500):
    r = np.random.default_rng(seed); n = int(RATE * dur); t = np.arange(n) / RATE
    env = (1 - np.exp(-t * 18)) * np.exp(-t * 3.2)
    return _filt(r.uniform(-1, 1, n), lo=lo, hi=hi) * env

def launcher_shot(seed, big=True):
    n = int(RATE * 1.6); base = shot(seed, f0=55 if big else 70, boom=1.5, crack=0.6, tail=0.5, tail_len=1.0, dur=1.6,
                                    echoes=((0.14, 0.4), (0.33, 0.25), (0.6, 0.15)))
    out = base * 0.8; _put(out, 0.05, whoosh(seed + 1, 1.0, 500, 4200), 0.5 if big else 0.4)
    return _norm(out, 0.92)

def explosion():
    n = int(RATE * 2.2); t = np.arange(n) / RATE; r = np.random.default_rng(77)
    x = _filt(r.uniform(-1, 1, n), lo=25, hi=500) * np.exp(-t * 2.4) * 3.0
    x += _filt(r.uniform(-1, 1, n), lo=200, hi=4000) * np.exp(-t * 9) * 1.2
    x += np.sin(2 * np.pi * 40 * (1 + 2 * np.exp(-t * 6)) * t) * np.exp(-t * 4) * 1.6
    x += _filt(r.uniform(-1, 1, n), lo=3000, hi=9000) * np.exp(-t * 60) * 1.4
    for d, g in ((0.2, 0.3), (0.45, 0.2), (0.8, 0.12)):
        k = int(RATE * d); x[k:] += _filt(x, hi=1500)[:n - k] * g
    return _norm(x, 0.95)

def tone(f, dur, g=0.5, decay=8):
    t = np.arange(int(RATE * dur)) / RATE
    return (np.sin(2 * np.pi * f * t) + 0.35 * np.sin(2 * np.pi * f * 2 * t) + 0.15 * np.sin(2 * np.pi * f * 3.01 * t)) * np.exp(-t * decay) * g

def cash():
    buf = np.zeros(int(RATE * 0.9))
    _put(buf, 0.0, click(901, 3500, 0.06, 0.5), 0.8)
    _put(buf, 0.05, tone(1318, 0.5, 0.5, 6), 0.8); _put(buf, 0.14, tone(1760, 0.6, 0.5, 5), 0.8)
    for i in range(7): _put(buf, 0.2 + i * 0.045, click(910 + i, 5200 + i * 150, 0.03, 0.4, 6400), 0.5)
    return _norm(buf, 0.8)

def box_open():
    buf = np.zeros(int(RATE * 1.4))
    _put(buf, 0.0, scrape(920, 0.5, 300, 1800), 0.8); _put(buf, 0.45, clack(921, 1600, True), 0.9)
    for i, f in enumerate((523, 659, 784, 1047)): _put(buf, 0.6 + i * 0.1, tone(f, 0.5, 0.4, 5), 0.8)
    return _norm(buf, 0.8)

def box_ready():
    buf = np.zeros(int(RATE * 1.0))
    _put(buf, 0.0, tone(988, 0.7, 0.5, 4), 0.9); _put(buf, 0.12, tone(1319, 0.8, 0.5, 4), 0.9); _put(buf, 0.26, tone(1568, 0.9, 0.4, 3.5), 0.8)
    return _norm(buf, 0.8)

def _mix(*parts):
    out = np.zeros(max(len(p) for p in parts))
    for p in parts: out[:len(p)] += p
    return out

def box_tick():
    return _norm(_mix(click(930, 2600, 0.05, 0.5, 3800), tone(880, 0.06, 0.3, 40)), 0.7)

def empty_click():
    return _norm(_mix(click(940, 2800, 0.05, 0.5, 5000), thud(260, 0.05, 0.4)), 0.7)

def sound_table():
    pump = pump_action(200)
    return {
        "shot_pistol": shot(1, f0=140, boom=0.8, crack=1.1, tail=0.25, tail_len=0.4, echoes=((0.07, 0.2),), dur=0.7),
        "shot_pistol_light": shot(2, f0=180, boom=0.5, crack=1.3, tail=0.2, tail_len=0.3, lp=11000, dur=0.55),
        "shot_smg": shot(3, f0=125, boom=0.8, crack=1.1, tail=0.22, tail_len=0.35, dur=0.5),
        "shot_smg_light": shot(4, f0=170, boom=0.45, crack=1.0, tail=0.12, tail_len=0.25, lp=6500, dur=0.4, hiss=0.3),
        "shot_smg_heavy": shot(5, f0=100, boom=1.1, crack=1.0, tail=0.3, tail_len=0.4, dur=0.55),
        "shot_ar": shot(6, f0=88, boom=1.0, crack=1.2, tail=0.32, tail_len=0.5, echoes=((0.11, 0.18),), dur=0.7),
        "shot_ar_burst": shot(7, f0=95, boom=0.9, crack=1.3, tail=0.25, tail_len=0.4, dur=0.55),
        "shot_ar_heavy": shot(8, f0=72, boom=1.3, crack=1.1, tail=0.35, tail_len=0.55, echoes=((0.13, 0.2),), dur=0.75),
        "shot_shotgun_pump": with_rack(shot(9, f0=58, boom=1.5, crack=1.2, tail=0.4, tail_len=0.7, echoes=((0.12, 0.25),), dur=0.9), 0.42, pump, 1.0),
        "shot_shotgun_semi": shot(10, f0=62, boom=1.4, crack=1.2, tail=0.35, tail_len=0.55, dur=0.75),
        "shot_shotgun_auto": shot(11, f0=68, boom=1.3, crack=1.1, tail=0.28, tail_len=0.4, dur=0.6),
        "shot_shotgun_double": shot(12, f0=50, boom=1.8, crack=1.3, tail=0.45, tail_len=0.8, echoes=((0.1, 0.3), (0.22, 0.15)), dur=1.0),
        "shot_lmg": shot(13, f0=78, boom=1.2, crack=1.1, tail=0.3, tail_len=0.45, dur=0.6),
        "shot_lmg_heavy": shot(14, f0=62, boom=1.5, crack=1.0, tail=0.35, tail_len=0.55, dur=0.7),
        "shot_dmr": shot(15, f0=78, boom=1.2, crack=1.5, tail=0.4, tail_len=0.7, echoes=((0.15, 0.25), (0.34, 0.12)), dur=1.0),
        "shot_sniper": with_rack(shot(16, f0=52, boom=1.6, crack=1.8, tail=0.5, tail_len=1.0, echoes=((0.17, 0.3), (0.38, 0.2), (0.7, 0.1)), dur=1.6), 0.85, pump, 1.6),
        "shot_sniper_heavy": with_rack(shot(17, f0=45, boom=1.9, crack=1.7, tail=0.55, tail_len=1.1, echoes=((0.19, 0.3), (0.42, 0.2), (0.75, 0.1)), dur=1.7), 0.85, pump, 1.7),
        "shot_launcher": launcher_shot(18, True),
        "shot_launcher_light": launcher_shot(19, False),
        "explosion": explosion(),
        "reload_pistol": reload_sound("pistol"), "reload_smg": reload_sound("smg"), "reload_ar": reload_sound("ar"),
        "reload_shotgun": reload_sound("shotgun"), "reload_lmg": reload_sound("lmg"), "reload_sniper": reload_sound("sniper"),
        "reload_launcher": reload_sound("launcher"),
        "empty": empty_click(), "buy": cash(), "box_open": box_open(), "box_tick": box_tick(), "box_ready": box_ready(),
    }

def build_sounds(files, ogg):
    """Writes the ogg files and the lettuce:zm.* events the plugin plays (zm.shot.<set>, zm.reload.<kind>, zm.empty ...)."""
    events = {}
    for name, samples in sound_table().items():
        files[NS + f"sounds/zombies/{name}.ogg"] = ogg(samples)
        event = "zm." + name.replace("shot_", "shot.", 1).replace("reload_", "reload.", 1)
        events[event] = {"sounds": [f"lettuce:zombies/{name}"]}
    files[NS + "sounds.json"] = json.dumps(events, indent=1, sort_keys=True).encode()

def build(files, png, ogg):
    build_models(files, png)
    build_sounds(files, ogg)

if __name__ == "__main__":
    import sys
    if sys.argv[1:] == ["preview"]:
        contact_sheet()
        print("/tmp/zombies-guns.png")
