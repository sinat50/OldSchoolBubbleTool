"""Makes app/src/main/assets/dps/gear_summaries.bin: every wearable item's icon in brief, for the DPS Calculator's
Import my gear, which recognises your worn gear from these instead of item pictures (none are kept in the app for it).

Each icon is RuneLite's picture of the item as the game draws it (a 36 x 32 canvas, static.runelite.net), shrunk to
9 x 8 squares of 4 x 4 pixels: for each square, the average colour of the item's own pixels, and how many of the square's
16 pixels are the item, its black outline and its shadow. The outline and shadow are counted apart from the colour
because the game's brightness setting changes only the item's colours: mixed into the average, they made every item
score badly and look-alikes nearly tie (.scratch/gear-fingerprints/research.md, December 2026). That's 360 bytes an item,
a few blocks of colour, not a picture (the owner's limit, November 2026: 9 x 8 squares at the most; the outline and
shadow counts agreed 26 December 2026). Icons are read from tools/items/icon_cache/ (on this computer only, filled by
tools/items/build_icons.py) if they're there, otherwise downloaded (not saved). No pictures go into the app.

File layout: "GSM2", the number of icons (4 bytes), then for each: its item ID (4 bytes; items that look exactly alike
share the icon of the lowest ID among them, see items/canvas.tsv), its equipment slot (1 byte, an index into SLOTS
below, which must match CalculatorItems.SLOT_ORDER), its kind (1 byte: 1 for a lava cape, whose texture the
brightness setting changes only about half as much, 0 for the rest), then 72 squares, row by row: red, green, blue (1 byte
each) and the counts packed into 2 bytes (item x 1024 + outline x 32 + shadow).

Usage (from the project folder; needs Pillow): python tools/dps/build_gear_summaries.py
"""
import io, os, re, struct, sys, urllib.request
from PIL import Image   # (pip install pillow)

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..')
ASSETS = os.path.join(ROOT, 'app', 'src', 'main', 'assets')
SLOTS = ['head', 'cape', 'neck', 'ammo', 'weapon', 'body', 'shield', 'legs', 'hands', 'feet', 'ring']
ICON = 'https://static.runelite.net/cache/item/icon/{}.png'
AGENT = 'OldSchoolBubbleTool gear summary builder (github.com/sinat50/OldSchoolBubbleTool)'
W, H, GX, GY = 36, 32, 9, 8
BW, BH = W // GX, H // GY


def lines(name):
    with open(os.path.join(ASSETS, 'items', name), encoding='utf-8') as f:
        return [l.rstrip('\n').split('\t') for l in f if l.strip() and not l.startswith('#')]


shared = {int(a): int(b) for a, b in lines('canvas.tsv')}
slot_of = {}
for f in lines('items.tsv'):
    if len(f) > 2 and f[2] in SLOTS:
        icon = shared.get(int(f[0]), int(f[0]))
        slot_of.setdefault(icon, f[2])


def picture(i):
    local = os.path.join(ROOT, 'tools', 'items', 'icon_cache', f'{i}.png')
    if os.path.exists(local):
        return Image.open(local).convert('RGBA')
    try:
        req = urllib.request.Request(ICON.format(i), headers={'User-Agent': AGENT})
        with urllib.request.urlopen(req, timeout=30) as r:
            return Image.open(io.BytesIO(r.read())).convert('RGBA')
    except Exception as e:
        print(f'  no icon for {i}: {e}', file=sys.stderr)
        return None


OUTLINE = 1             # an item's outline is black (0, 0, 0 or 1, 1, 1)
SHADOW = (48, 32, 32)   # and its shadow, below and to the right, always this colour


def summary(img):
    px = img.load()
    out = bytearray()
    for cy in range(GY):
        for cx in range(GX):
            r = g = b = item = outline = shadow = 0
            for y in range(cy * BH, (cy + 1) * BH):
                for x in range(cx * BW, (cx + 1) * BW):
                    pr, pg, pb, pa = px[x, y]
                    if pa <= 128:
                        continue
                    if (pr, pg, pb) == SHADOW:
                        shadow += 1
                    elif max(pr, pg, pb) <= OUTLINE:
                        outline += 1
                    else:
                        r += pr; g += pg; b += pb; item += 1
            n = item or 1
            out += struct.pack('>BBBH', round(r / n), round(g / n), round(b / n), item * 1024 + outline * 32 + shadow)
    return out


# Lava capes: drawn with a moving texture (measured on the owner's fire cape at two brightness settings)
LAVA = re.compile(r'(Fire|Infernal) (max )?cape\b')
name_of = {int(f[0]): f[1] for f in lines('items.tsv')}

entries = []
for icon in sorted(slot_of):
    img = picture(icon)
    if img is None or img.size != (W, H):
        continue
    kind = 1 if LAVA.match(name_of.get(icon, '')) else 0
    entries.append(struct.pack('>iBB', icon, SLOTS.index(slot_of[icon]), kind) + summary(img))
out = os.path.join(ASSETS, 'dps', 'gear_summaries.bin')
with open(out, 'wb') as f:
    f.write(b'GSM2' + struct.pack('>i', len(entries)) + b''.join(entries))
print(f'{len(entries)} icons, {os.path.getsize(out) // 1024} KB: {out}')
