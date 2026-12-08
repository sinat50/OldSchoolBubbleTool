"""Makes assets/puzzle_tiles.bin: a short colour summary of every tile of every puzzle box, for the Puzzle Box Solver.

The app comes with these summaries instead of the solved pictures. This script reads each solved picture from the
OSRS Wiki while it runs and never saves it. Each picture is cut into its 25 tiles, and the middle 80% of each tile
is shrunk to 8 x 8 average colours (exactly as TileMatcher.kt does to the tiles on your screen).

The file: "PZL1", the number of puzzles (1 byte), then for each puzzle its name's length (1 byte), its name, and
25 tiles x 8 x 8 cells x red, green, blue (1 byte each).

Then the look-alike tiles (added December 2026): "LOOK", how many pairs (1 byte), and for each pair 55 bytes: the
puzzle's number in the list (from 0), the two tiles, the box they differ in (left, top, right, bottom, each in 200ths
of a cell: a cell is a tile plus half a line on each side, as above), and how they differ there: the first tile's
colours minus the second's, halved, as 4 x 4 squares x red, green, blue (1 signed byte each). A pair is two tiles
whose summaries differ by under 1.5 (TileMatcher.LOOK_ALIKE): the Castle's 5 and 9 and the Tree's 0 and 4, and 10 and
14, which differ only in a corner the middle 80% barely reaches. The app tells them apart by that corner
(TileMatcher.cornerScore). No colours of either tile are kept for it, only the difference between the two.

A new puzzle box: add it to PUZZLES below and run this again. No change to the app's code is needed.

Needs Pillow and numpy. Usage (from the project folder): python tools/puzzle-box/build_tile_fingerprints.py
With --cache it reads the pictures from tools/puzzle-box/picture_cache (get_test_pictures.py) instead of the wiki.
"""
import io, os, sys, urllib.request
import numpy as np
from PIL import Image

# Puzzle name as the app shows it, and its picture on the wiki
PUZZLES = [
    ('Castle', 'Castle_puzzle_solved.png'),
    ('Tree', 'Tree_puzzle_solved.png'),
    ('Troll', 'Troll_puzzle_solved.png'),
    ('Zulrah', 'Zulrah_puzzle_solved.png'),
    ('Cerberus', 'Cerberus_puzzle_solved.png'),
    ('Gnome child', 'Gnome_child_puzzle_solved.png'),
    ('Theatre of Blood', 'Theatre_of_Blood_puzzle_solved.png'),
]
WIKI = 'https://oldschool.runescape.wiki/images/'
AGENT = 'OldSchoolBubbleTool picture builder (github.com/sinat50/OldSchoolBubbleTool)'
GRID, SAMPLE, INNER = 5, 8, 0.8    # INNER: the middle 80% of each cell (the same in TileMatcher.kt)
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'app', 'src', 'main', 'assets', 'puzzle_tiles.bin')


def download(name):
    request = urllib.request.Request(WIKI + name, headers={'User-Agent': AGENT})
    data = urllib.request.urlopen(request, timeout=30).read()
    if data[:8] != b'\x89PNG\r\n\x1a\n':
        raise SystemExit(f'{name}: the wiki did not send a picture')
    return data


# Where the tiles are in the wiki pictures (all 284 x 283, with the puzzle window's brown frame round them): each tile
# is 46 x 46 pixels, the first one's top left corner at 19,18, one every 50 pixels (PuzzleAllBoxesTest measures the
# same). The pictures are cut the way the app cuts the screen (PuzzleFinder.findBox): each cell is one tile plus half
# a line on each side, so cells are 50 pixels and start in the middle of the line before the first tile (16.5, 15.5).
# The summaries' squares then fall on exactly the same parts of a tile in the picture and on the screen. (Before
# November 2026 the pictures were cut at the tiles' outer edges, 246 pixels for 5 cells, which put the squares up to
# 2 pixels off, half a square: .scratch/puzzle-box-fingerprints/research.md.)
PICTURE_SIZE = (284, 283)
FIRST_X, FIRST_Y, STEP = 16.5, 15.5, 50.0


def colours(rgba):
    if (rgba.shape[1], rgba.shape[0]) != PICTURE_SIZE:
        raise SystemExit(f'the wiki picture is {rgba.shape[1]} x {rgba.shape[0]}, not {PICTURE_SIZE}: '
                         'measure where its tiles are again and change FIRST_X, FIRST_Y and STEP')
    return rgba[:, :, :3].astype(np.int64) * (rgba[:, :, 3:] > 0)     # see-through corners count as black


def fingerprint(rgb):
    out = bytearray()
    for tile in range(GRID * GRID):
        x0 = FIRST_X + (tile % GRID) * STEP + STEP * (1 - INNER) / 2
        y0 = FIRST_Y + (tile // GRID) * STEP + STEP * (1 - INNER) / 2
        inner = STEP * INNER
        for cy in range(SAMPLE):
            sy0 = int(y0 + inner * cy / SAMPLE)
            sy1 = max(sy0 + 1, int(y0 + inner * (cy + 1) / SAMPLE))
            for cx in range(SAMPLE):
                sx0 = int(x0 + inner * cx / SAMPLE)
                sx1 = max(sx0 + 1, int(x0 + inner * (cx + 1) / SAMPLE))
                average = rgb[sy0:sy1, sx0:sx1].reshape(-1, 3).mean(0)
                out += bytes(int(round(c)) for c in average)
    return bytes(out)


# Look-alike tiles: two tiles whose summaries differ by less than this on average (TileMatcher.LOOK_ALIKE)
LOOK_ALIKE = 1.5
CORNER = 4           # the part they differ in is summed up as 4 x 4 squares
CLEAR = 30           # a pixel differs clearly when its red + green + blue differences add up to more than this
TILE = 46            # a tile's size in the wiki picture; it starts 2.5 pixels into its cell
INTO_CELL = 2.5


def look_alikes(number, rgb, summary):
    """The puzzle's look-alike pairs, each as the 55 bytes described at the top"""
    tiles = np.frombuffer(summary, np.uint8).astype(float).reshape(GRID * GRID, -1)
    out = []
    for a in range(GRID * GRID - 1):
        for b in range(a + 1, GRID * GRID - 1):      # (never the corner tile 24, the empty space)
            if np.abs(tiles[a] - tiles[b]).mean() >= LOOK_ALIKE:
                continue
            ax, ay = int(FIRST_X + INTO_CELL) + (a % GRID) * int(STEP), int(FIRST_Y + INTO_CELL) + (a // GRID) * int(STEP)
            bx, by = int(FIRST_X + INTO_CELL) + (b % GRID) * int(STEP), int(FIRST_Y + INTO_CELL) + (b // GRID) * int(STEP)
            ta, tb = rgb[ay:ay + TILE, ax:ax + TILE], rgb[by:by + TILE, bx:bx + TILE]
            ys, xs = np.nonzero(np.abs(ta - tb).sum(2) > CLEAR)
            if len(xs) == 0:
                print(f'  tiles {a} and {b} look exactly the same: nothing to tell them apart by')
                continue
            x0, x1, y0, y1 = xs.min(), xs.max() + 1, ys.min(), ys.max() + 1
            squares = []
            for cy in range(CORNER):
                sy0 = y0 + (y1 - y0) * cy // CORNER
                sy1 = max(sy0 + 1, y0 + (y1 - y0) * (cy + 1) // CORNER)
                for cx in range(CORNER):
                    sx0 = x0 + (x1 - x0) * cx // CORNER
                    sx1 = max(sx0 + 1, x0 + (x1 - x0) * (cx + 1) // CORNER)
                    difference = (ta[sy0:sy1, sx0:sx1] - tb[sy0:sy1, sx0:sx1]).reshape(-1, 3).mean(0)
                    squares += [int(round(d / 2)) & 0xFF for d in difference]      # halved, as a signed byte
            box = [int(round((v + INTO_CELL) / STEP * 200)) for v in (x0, y0, x1, y1)]
            print(f'  look-alike tiles {a} and {b}: they differ in {len(xs)} pixels, x {x0}-{x1 - 1}, y {y0}-{y1 - 1}')
            out.append(bytes([number, a, b] + box + squares))
    return out


def main():
    cached = '--cache' in sys.argv[1:]
    out = bytearray(b'PZL1') + bytes([len(PUZZLES)])
    pairs = []
    for number, (name, picture) in enumerate(PUZZLES):
        if cached:
            data = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'picture_cache', picture), 'rb').read()
        else:
            data = download(picture)
        rgb = colours(np.asarray(Image.open(io.BytesIO(data)).convert('RGBA')))
        encoded = name.encode('utf-8')
        summary = fingerprint(rgb)
        out += bytes([len(encoded)]) + encoded + summary
        print(name)
        pairs += look_alikes(number, rgb, summary)
    out += b'LOOK' + bytes([len(pairs)]) + b''.join(pairs)
    with open(OUT, 'wb') as f:
        f.write(out)
    print(f'{len(PUZZLES)} puzzles, {len(pairs)} look-alike pairs, {len(out):,} bytes: {os.path.normpath(OUT)}')


main()
