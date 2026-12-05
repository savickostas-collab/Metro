"""Builds a synthetic 3DS theme (body_LZ.bin + info.smdh + BGM.bcstm zip) for tests.

Texture encoding mirrors Usagi 3DS Theme Editor: RGB565, 8x8 tiles in row-major
order, Morton order inside each tile.
"""
import math, os, struct, sys, zipfile, random
from PIL import Image, ImageDraw

out = sys.argv[1]
bgm = sys.argv[2] if len(sys.argv) > 2 else None
os.makedirs(out, exist_ok=True)

def morton_xy(i):
    x = y = 0
    for b in range(3):
        x |= ((i >> (2 * b)) & 1) << b
        y |= ((i >> (2 * b + 1)) & 1) << b
    return x, y

def encode565(img, tw, th):
    canvas = Image.new("RGB", (tw, th), (0, 0, 0))
    canvas.paste(img, (0, 0))
    px = canvas.load()
    data = bytearray(tw * th * 2)
    per_row = tw // 8
    for j in range(tw * th):
        x, y = morton_xy(j & 63)
        t = j >> 6
        x += (t % per_row) * 8
        y += (t // per_row) * 8
        r, g, b = px[x, y]
        v = ((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3)
        struct.pack_into("<H", data, j * 2, v)
    return bytes(data)

def q(c):
    r, g, b = c
    r5, g6, b5 = r >> 3, g >> 2, b >> 3
    return (((r5 << 3) | (r5 >> 2)) << 16) | (((g6 << 2) | (g6 >> 4)) << 8) | ((b5 << 3) | (b5 >> 2))

# --- pictures -------------------------------------------------------------
top = Image.new("RGB", (412, 240))
d = ImageDraw.Draw(top)
for y in range(240):
    t = y / 239
    d.line([(0, y), (411, y)], fill=(int(40 + 200 * t), int(60 + 90 * t), int(160 - 40 * t)))
d.ellipse([290, 40, 370, 120], fill=(255, 236, 160))
random.seed(3)
for i in range(60):
    x, y = random.randint(0, 411), random.randint(0, 120)
    d.point((x, y), fill=(255, 255, 255))
pts = [(0, 240), (0, 170)]
for x in range(0, 413, 20):
    pts.append((x, 170 - int(40 * abs(math.sin(x / 47.0))) - (x % 60) // 3))
pts += [(412, 240)]
d.polygon(pts, fill=(52, 40, 90))
d.polygon([(0, 240), (0, 205), (140, 185), (260, 210), (412, 190), (412, 240)], fill=(30, 22, 60))

bot = Image.new("RGB", (320, 240))
d2 = ImageDraw.Draw(bot)
for y in range(240):
    d2.line([(0, y), (319, y)], fill=(250 - y // 6, 236 - y // 5, 214 - y // 8))
for yy in range(0, 240, 24):
    for xx in range(0, 320, 24):
        if (xx // 24 + yy // 24) % 2 == 0:
            d2.ellipse([xx + 8, yy + 8, xx + 16, yy + 16], fill=(244, 196, 160))

top_tex = encode565(top, 512, 256)
bot_tex = encode565(bot, 512, 256)

# --- body -----------------------------------------------------------------
HDR = 0xD0
cursor = bytes([20, 120, 220, 60, 170, 255, 170, 225, 255, 200, 240, 255])  # dark, main, light, glow
file_ = bytes([150, 110, 80, 250, 232, 210, 255, 250, 240]) + bytes([0, 0, 0, 80])
off_cursor = HDR
off_file = off_cursor + len(cursor)
off_top = (off_file + len(file_) + 0x7F) & ~0x7F
off_bot = off_top + len(top_tex)
size = off_bot + len(bot_tex)
body = bytearray(size)
struct.pack_into("<I", body, 0x00, 1)
body[0x05] = 1
struct.pack_into("<IIIII", body, 0x0C, 3, 1, 0, off_top, 0)  # top: texture, single
struct.pack_into("<III", body, 0x20, 3, 1, off_bot)          # bottom: texture, single
struct.pack_into("<II", body, 0x2C, 1, off_cursor)
struct.pack_into("<II", body, 0x48, 1, off_file)
body[off_cursor:off_cursor + len(cursor)] = cursor
body[off_file:off_file + len(file_)] = file_
body[off_top:off_top + len(top_tex)] = top_tex
body[off_bot:off_bot + len(bot_tex)] = bot_tex

# literal-only LZ11 stream (valid; the real-file test covers back-references)
lz = bytearray([0x11]) + struct.pack("<I", size)[:3]
for i in range(0, size, 8):
    lz.append(0)
    lz += body[i:i + 8]
open(os.path.join(out, "body_LZ.bin"), "wb").write(lz)

# --- SMDH -----------------------------------------------------------------
smdh = bytearray(0x36C0)
smdh[0:4] = b"SMDH"
title = "Twilight Hills".encode("utf-16le")
author = "Clamshell tests".encode("utf-16le")
base = 0x08 + 1 * 0x200
smdh[base:base + len(title)] = title
smdh[base + 0x180:base + 0x180 + len(author)] = author
open(os.path.join(out, "info.smdh"), "wb").write(smdh)

top.save(os.path.join(out, "preview_top.png"))
with open(os.path.join(out, "top_expect.txt"), "w") as f:
    for (x, y) in [(0, 0), (7, 7), (8, 0), (100, 50), (330, 80), (411, 239), (200, 230), (13, 201)]:
        f.write(f"{x},{y},{q(top.getpixel((x, y)))}\n")
with open(os.path.join(out, "bot_expect.txt"), "w") as f:
    for (x, y) in [(0, 0), (12, 12), (319, 239), (160, 120), (37, 99)]:
        f.write(f"{x},{y},{q(bot.getpixel((x, y)))}\n")

with zipfile.ZipFile(os.path.join(out, "Twilight_Hills.zip"), "w") as z:
    z.write(os.path.join(out, "body_LZ.bin"), "Twilight Hills/body_LZ.bin")
    z.write(os.path.join(out, "info.smdh"), "Twilight Hills/info.smdh")
    if bgm:
        z.write(bgm, "Twilight Hills/BGM.bcstm")
print("ok", size, len(lz))
