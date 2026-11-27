"""Makes assets/puzzle_tiles.bin: a short colour summary of every tile of every puzzle box, for the Puzzle Box Solver.

The app comes with these summaries instead of the solved pictures. This script reads each solved picture from the
OSRS Wiki while it runs and never saves it. Each picture is cut into its 25 tiles, and the middle 80% of each tile
is shrunk to 8 x 8 average colours (exactly as TileMatcher.kt does to the tiles on your screen).

The file: "PZL1", the number of puzzles (1 byte), then for each puzzle its name's length (1 byte), its name, and
25 tiles x 8 x 8 cells x red, green, blue (1 byte each).

A new puzzle box: add it to PUZZLES below and run this again. No change to the app's code is needed.

Needs Pillow and numpy. Usage (from the project folder): python tools/puzzle-box/build_tile_fingerprints.py
"""
import io, os, urllib.request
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


def main():
    out = bytearray(b'PZL1') + bytes([len(PUZZLES)])
    for name, picture in PUZZLES:
        rgba = np.asarray(Image.open(io.BytesIO(download(picture))).convert('RGBA'))
        encoded = name.encode('utf-8')
        out += bytes([len(encoded)]) + encoded + fingerprint(colours(rgba))
    with open(OUT, 'wb') as f:
        f.write(out)
    print(f'{len(PUZZLES)} puzzles, {len(out):,} bytes: {os.path.normpath(OUT)}')


main()
