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

# --- CWAV sound effects (DSP-ADPCM with zero coefficients: sample = nibble * scale) ---
def make_cwav(freq, n, rate=32730):
    frames = (n + 13) // 14
    data = bytearray(); expect = []
    k = 0
    for fr in range(frames):
        chunk = [int(9000 * math.sin(2 * math.pi * freq * (k + i) / rate) * math.exp(-(k + i) / (n / 3))) for i in range(14)]
        k += 14
        peak = max(1, max(abs(v) for v in chunk))
        sh = 0
        while sh < 12 and peak / (1 << sh) > 7: sh += 1
        scale = 1 << sh
        nibs = [max(-8, min(7, int(round(v / scale)))) for v in chunk]
        data.append((0 << 4) | sh)
        for a, b in zip(nibs[0::2], nibs[1::2]): data.append(((a & 0xF) << 4) | (b & 0xF))
        for v in nibs: expect.append(v * scale)
    expect = expect[:n]
    info = bytearray(0x1C)
    info[0:4] = b"INFO"; info[8] = 2; info[9] = 0
    struct.pack_into("<III", info, 0x0C, rate, 0, n)
    table = bytearray(struct.pack("<I", 1)) + struct.pack("<HHI", 0x7100, 0, 0x0C)
    chnf = bytearray(struct.pack("<HHIHHII", 0x1F00, 0, 0x18, 0x0300, 0, 0x14, 0))
    adpcm = bytearray(0x30)
    blob_info = info + table + chnf + adpcm
    struct.pack_into("<I", blob_info, 4, len(blob_info))
    datab = bytearray(b"DATA") + struct.pack("<I", 0) + bytes(0x18) + data
    struct.pack_into("<I", datab, 4, len(datab))
    hdr = bytearray(0x40)
    hdr[0:4] = b"CWAV"; hdr[4:6] = b"\xff\xfe"
    struct.pack_into("<HI", hdr, 6, 0x40, 0x02010000)
    info_off = 0x40; data_off = info_off + len(blob_info)
    total = data_off + len(datab)
    struct.pack_into("<IHH", hdr, 0x0C, total, 2, 0)
    struct.pack_into("<HHII", hdr, 0x14, 0x7000, 0, info_off, len(blob_info))
    struct.pack_into("<HHII", hdr, 0x20, 0x7001, 0, data_off, len(datab))
    return bytes(hdr + blob_info + datab), expect

cw_cursor, exp_cursor = make_cwav(1500, 2400)
cw_launch, _ = make_cwav(700, 5000)
open(os.path.join(out, "cursor.bcwav"), "wb").write(cw_cursor)
with open(os.path.join(out, "cursor_expect.txt"), "w") as fh: fh.write(",".join(map(str, exp_cursor)))
sfx_block = bytearray(struct.pack("<ii", 2, 0x64))
for kind in range(8):
    if kind == 4: sfx_block += bytes(44)
    blob = cw_cursor if kind == 0 else (cw_launch if kind == 1 else b"")
    sfx_block += struct.pack("<ii", len(blob), 0x50 if blob else 1) + blob

# --- body -----------------------------------------------------------------
HDR = 0xD0
cursor = bytes([20, 120, 220, 60, 170, 255, 170, 225, 255, 200, 240, 255])  # dark, main, light, glow
file_ = bytes([150, 110, 80, 250, 232, 210, 255, 250, 240]) + bytes([0, 0, 0, 80])
off_cursor = HDR
off_file = off_cursor + len(cursor)
off_top = (off_file + len(file_) + 0x7F) & ~0x7F
off_bot = off_top + len(top_tex)
off_sfx = off_bot + len(bot_tex)
size = off_sfx + len(sfx_block)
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
struct.pack_into("<III", body, 0xB8, 1, len(sfx_block), off_sfx)
body[off_sfx:off_sfx + len(sfx_block)] = sfx_block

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
