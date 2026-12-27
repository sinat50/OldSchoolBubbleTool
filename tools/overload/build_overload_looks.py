"""Makes app/src/main/assets/overload/looks.tsv: what the Overload Timer looks for in the game's buff bar.

- potion: its name, the two limits below, and the overload's icon in brief, 9 x 8 squares of 4 x 4 game pixels, each with the item's average colour there
  (red, green, blue) and how much of the square the item covers. That's a few blocks of colour, not a picture (the
  owner's limit: 9 x 8 at the most). The soft shadow beside the item is left out. Two looks: the Chambers of Xeric's
  (the weak, normal and strong one have exactly the same icon; this checks they still do) and the Nightmare Zone's.
- letter: the shape of each digit, "m" and "s" in the game's small font, which writes the time left ("4m", "25s"):
  how far it moves the pen, then its 8 rows, a bit for each game pixel from the pen.

No pictures and no font file go into the app. Sources (downloaded each run, nothing saved): RuneLite's item icons
(static.runelite.net) and its copy of the game's small font (runescape_small.ttf, BSD 2-Clause), at the commit below.
Drawn at 16 px, its own size, one font pixel is one game pixel.

Usage (from the project folder; needs Pillow): python tools/overload/build_overload_looks.py
Only needed again if the game changes an overload's icon or its small font (docs/updating.md, "Overload Timer").
"""
import io, os, sys, urllib.request
from PIL import Image, ImageDraw, ImageFont   # (pip install pillow)

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..')
OUT = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'overload', 'looks.tsv')
ICON = 'https://static.runelite.net/cache/item/icon/{}.png'
COMMIT = 'bb0fa42b3d9329ffe31115f1f20042c455def2e3'   # RuneLite, 14 November 2026 (the same as Better GE's)
FONT = ('https://raw.githubusercontent.com/runelite/runelite/' + COMMIT +
        '/runelite-client/src/main/resources/net/runelite/client/ui/runescape_small.ttf')
W, H, SQUARE = 36, 32, 4
SHADOW = (48, 32, 32)   # the soft shadow the game draws below-right of every item: not part of the item
TOP, ROWS = 2, 8        # where the letters are drawn, and how tall a digit is

# The 4-dose potions, whose icon the buff bar shows. More than one ID: they must look exactly the same.
# The two limits: how far an icon's colours may be from these squares and still be this overload, on average and in the
# square that's furthest off. The Chambers one looks like nothing else (every other item: 28 and 48 at least; in the
# recorded raid it's 12 and 35 at most). The Nightmare Zone's is a plain dark flask, so its limits are tighter: a
# blighted overload is 13 and 18 off, a super combat potion 17 and 35, a divine one 20 and 35.
POTIONS = [('chambers', (20988, 20992, 20996), 20, 44),   # Overload (-), Overload and Overload (+)
           ('nightmare', (11730,), 14, 24)]               # Overload (Nightmare Zone)


def get(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0 (icon summary script)'})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()


def summary(img):
    px = img.load()
    out = bytearray()
    for cy in range(0, H, SQUARE):
        for cx in range(0, W, SQUARE):
            item = [px[x, y][:3] for y in range(cy, cy + SQUARE) for x in range(cx, cx + SQUARE)
                    if px[x, y][3] > 128 and px[x, y][:3] != SHADOW]
            n = len(item)
            out += bytes([round(sum(p[c] for p in item) / n) for c in range(3)] + [round(n * 255 / SQUARE ** 2)]) if n else bytes(4)
    return out.hex()


def letter(ch, font):
    im = Image.new('L', (20, 24))
    d = ImageDraw.Draw(im)
    d.fontmode = '1'
    d.text((0, TOP), ch, font=font, fill=255)
    px = im.load()
    inked = [y for y in range(24) if any(px[x, y] for x in range(20))]
    advance = font.getlength(ch)
    if advance != int(advance) or max(inked) - min(inked) + 1 > ROWS:
        sys.exit(f'{ch!r} isn\'t the size expected')
    return int(advance), max(inked), px


lines = []
for name, ids, mean, worst in POTIONS:
    icons = [Image.open(io.BytesIO(get(ICON.format(i)))).convert('RGBA') for i in ids]
    if any(i.size != (W, H) for i in icons) or any(i.tobytes() != icons[0].tobytes() for i in icons):
        sys.exit(f'the {name} overloads no longer look the same: each different one needs its own line')
    lines.append(f'potion\t{name}\t{mean}\t{worst}\t{summary(icons[0])}')

font = ImageFont.truetype(io.BytesIO(get(FONT)), 16)
letters = {ch: letter(ch, font) for ch in '0123456789ms'}
foot = letters['0'][1]   # every letter stands on the same line
for ch, (advance, last, px) in letters.items():
    if last != foot:
        sys.exit(f'{ch!r} doesn\'t stand on the line')
    rows = [''.join('1' if px[x, y] else '0' for x in range(advance)) for y in range(foot - ROWS + 1, foot + 1)]
    lines.append(f'letter\t{ch}\t{advance}\t{" ".join(rows)}')

os.makedirs(os.path.dirname(OUT), exist_ok=True)
with open(OUT, 'w', encoding='utf-8', newline='\n') as f:
    f.write('# Overload Timer: the overloads\' icons as 9 x 8 colour squares (red, green, blue, cover) and the small font\'s\n'
            '# digits as rows of bits. Made by tools/overload/build_overload_looks.py from RuneLite (BSD 2-Clause, commit '
            + COMMIT[:10] + ').\n')
    f.write('\n'.join(lines) + '\n')
print(f'{len(lines)} lines, {os.path.getsize(OUT)} bytes: {os.path.normpath(OUT)}')
