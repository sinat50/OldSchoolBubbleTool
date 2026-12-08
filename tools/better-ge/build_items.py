"""Makes the Better GE tool's data in app/src/main/assets/ge/:

items.tsv    every item that can be traded on the Grand Exchange: its ID, its name as the game writes it, and its GE
             buy limit (blank if the wiki doesn't know it)
letters.tsv  the shape of each letter of the game's bold font, as numbers: how much ink each of its columns has in
             six bands from top to bottom. That's all the tool needs to work out what any item name looks like on the
             screen (GeReader). No font file and no pictures go into the app.

Sources (downloaded each run, nothing saved):
- the OSRS Wiki's real-time prices item list (prices.runescape.wiki/api/v2/osrs/mapping): which items trade on the
  GE, their IDs and buy limits. The wiki's names sometimes have an extra "(tablet)" or "(flatpack)" the game doesn't
  show, so the names come from:
- RuneLite's list of item names from the game's own data (static.runelite.net/cache/item/names.json)
- RuneLite's copy of the game's bold font (runescape_bold.ttf, BSD 2-Clause), at the commit below. Drawn at 16 px,
  its own size, one font pixel is one game pixel.

Then it checks: every name, drawn the way a phone shows the game (bigger, softened, with the game's black shadow),
must be read back as itself (the same reading as GeReader.kt). It prints any that aren't (python ... --check; about
a minute per screen size).

Usage (from the project folder; needs Pillow and numpy): py tools/better-ge/build_items.py [--check]
Run it again after a game update that adds tradeable items (docs/updating.md, "Better GE").
"""
import io, json, os, sys, urllib.request
from collections import defaultdict
import numpy as np                              # (pip install numpy)
from PIL import Image, ImageDraw, ImageFont     # (pip install pillow)

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..')
OUT = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'ge')
COMMIT = 'bb0fa42b3d9329ffe31115f1f20042c455def2e3'   # RuneLite, 14 November 2026 (the same as the Mixology tool's)
FONT = ('https://raw.githubusercontent.com/runelite/runelite/' + COMMIT +
        '/runelite-client/src/main/resources/net/runelite/client/ui/runescape_bold.ttf')
MAPPING = 'https://prices.runescape.wiki/api/v2/osrs/mapping'
NAMES = 'https://static.runelite.net/cache/item/names.json'
AGENT = 'OldSchoolBubbleTool Better GE data builder (github.com/sinat50/OldSchoolBubbleTool)'

# Must match GeReader.kt: the letters are drawn with their top at row TOP, which puts a capital's top at row CAP_TOP;
# the six bands are these rows (from the capital's top: ascenders, the x-height in four, then the tails of g, p, y)
TOP = 5
CAP_TOP = 7
ROWS = 24
BANDS = [(0, 9), (9, 11), (11, 13), (13, 15), (15, 17), (17, 24)]


def get(url):
    req = urllib.request.Request(url, headers={'User-Agent': AGENT})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()


def crisp(text, font):
    """The text in the bold font, at its own size, sharp (no smoothing): which game pixels are ink"""
    im = Image.new('L', (520, ROWS))
    d = ImageDraw.Draw(im)
    d.fontmode = '1'
    d.text((2, TOP), text, font=font, fill=255)
    return np.array(im) > 0


def bands(mask):
    """Ink per column in each band, from the first inked column to the last"""
    cols = np.where(mask.any(0))[0]
    sub = mask[:, cols.min():cols.max() + 1]
    return np.stack([sub[a:b].sum(0) for a, b in BANDS]).astype(int)


def letter_table(font, chars):
    """Each letter: how far it moves the pen on, where its ink starts from the pen, and its ink per column and band"""
    table = {}
    for ch in sorted(chars):
        m = crisp(ch, font)
        advance = font.getlength(ch)
        if advance != int(advance):
            sys.exit('letter %r moves the pen a fraction of a pixel (%s): the app can\'t add it up' % (ch, advance))
        cols = np.where(m.any(0))[0]
        if len(cols) == 0:
            table[ch] = (int(advance), 0, np.zeros((len(BANDS), 0), int))   # a space
        else:
            table[ch] = (int(advance), int(cols.min()) - 2, bands(m))
    return table


def compose(name, table):
    """A name's ink per column and band, added up from its letters (as GeReader.shapeOf does)"""
    pen = 0
    parts = []
    for ch in name:
        adv, left, b = table[ch]
        if b.shape[1]:
            parts.append((pen + left, b))
        pen += adv
    start = min(x for x, _ in parts)
    end = max(x + b.shape[1] for x, b in parts)
    out = np.zeros((len(BANDS), end - start), int)
    for x, b in parts:
        out[:, x - start:x - start + b.shape[1]] += b
    # (trimmed to its inked columns, as the screen's reading is)
    cols = np.where(out.any(0))[0]
    return out[:, cols.min():cols.max() + 1]


def main():
    check = '--check' in sys.argv
    font = ImageFont.truetype(io.BytesIO(get(FONT)), 16)
    mapping = json.loads(get(MAPPING))
    game_names = json.loads(get(NAMES))
    items = []
    for it in mapping:
        name = game_names.get(str(it['id'])) or it['name']   # (a brand-new item may not be in RuneLite's list yet)
        items.append((name, it['id'], it.get('limit')))
    items.sort(key=lambda x: (x[0].lower(), x[1]))
    chars = set(''.join(n for n, _, _ in items)) | set('Grand Exchange: Set up offer Offer status Choose an item...')
    table = letter_table(font, chars)

    # The letters must add up to the whole name exactly, or the app would expect the wrong shape
    for name in sorted(set(n for n, _, _ in items)) + ['Grand Exchange', 'Grand Exchange: Set up offer',
                                                       'Grand Exchange: Offer status', 'Choose an item...']:
        whole = bands(crisp(name, font))
        if not np.array_equal(whole, compose(name, table)):
            sys.exit('%r: its letters don\'t add up to the name as drawn (kerning?)' % name)

    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, 'items.tsv'), 'w', encoding='utf-8', newline='\n') as f:
        f.write('# Better GE: every item traded on the Grand Exchange. ID, name as the game writes it, GE buy limit.\n')
        f.write('# Made by tools/better-ge/build_items.py from the OSRS Wiki\'s real-time prices item list and\n')
        f.write('# RuneLite\'s item names (BSD 2-Clause).\n')
        for name, iid, limit in items:
            f.write('%d\t%s\t%s\n' % (iid, name, '' if limit is None else limit))
    with open(os.path.join(OUT, 'letters.tsv'), 'w', encoding='utf-8', newline='\n') as f:
        f.write('# Better GE: the game\'s bold font, letter by letter, as numbers. Character code, how far it moves\n')
        f.write('# the pen, where its ink starts from the pen, then each column\'s ink in six bands (top to bottom).\n')
        f.write('# Made by tools/better-ge/build_items.py from RuneLite\'s runescape_bold.ttf (BSD 2-Clause, commit %s).\n'
                % COMMIT[:10])
        for ch, (adv, left, b) in sorted(table.items()):
            cols = ' '.join(','.join(str(v) for v in b[:, c]) for c in range(b.shape[1]))
            f.write('%d\t%d\t%d\t%s\n' % (ord(ch), adv, left, cols))
    names = len(set(n for n, _, _ in items))
    print('items.tsv: %d items (%d names), letters.tsv: %d letters' % (len(items), names, len(table)))
    if check:
        run_check(font, table, sorted(set(n for n, _, _ in items)))


# ---------------- The check: every name drawn like a phone shows it, and read back (as GeReader.kt) ----------------

BLUR = 0.2          # must match GeReader.BLUR
WIDTH_COST = 0.02   # must match GeReader.WIDTH_COST
TIE = 0.03          # must match GeReader.TIE


def ink(a):
    r, b = a[..., 0].astype(float), a[..., 2].astype(float)
    return np.clip((r - b - 40) / 180, 0, 1)


def blur(c):
    p = np.pad(c.astype(float), ((0, 0), (1, 1)))
    return BLUR * p[:, :-2] + (1 - 2 * BLUR) * p[:, 1:-1] + BLUR * p[:, 2:]


def grid(mask, x0, cap_y, s, cols):
    """The screen's ink averaged over each game pixel (cap_y = the screen row of a capital's top)"""
    y0 = cap_y - CAP_TOP * s

    def weights(start, n, size):   # how much of each screen pixel falls in each game pixel
        edges = start + np.arange(n + 1) * s
        px = np.arange(size)
        return np.clip(np.minimum(edges[1:, None], px[None] + 1) - np.maximum(edges[:-1, None], px[None]), 0, None)

    g = weights(y0, ROWS, mask.shape[0]) @ mask @ weights(x0, cols, mask.shape[1]).T / (s * s)
    cols_in = np.where(g.max(0) > 0.25)[0]
    g = g[:, cols_in.min():cols_in.max() + 1]
    return np.stack([g[a:b].sum(0) for a, b in BANDS])


def aligned(f, wc, shift):
    wf = f.shape[1]
    xs = np.arange(wc) + shift + (wf - wc) / 2
    return np.stack([np.interp(xs, np.arange(wf), f[k], left=0, right=0) for k in range(len(BANDS))])


def run_check(font, table, names):
    shapes = {n: blur(compose(n, table)) for n in names}
    by_width = defaultdict(list)
    for n, c in shapes.items():
        by_width[c.shape[1]].append(n)
    stacks = {w: np.stack([shapes[n] for n in ns]) for w, ns in by_width.items()}

    def read(f):
        wf = f.shape[1]
        found = []
        for wc in range(wf - 2, wf + 3):
            if wc not in stacks:
                continue
            m = stacks[wc]
            best = np.full(len(m), 9.0)
            best_shift = np.zeros(len(m))
            for shift in np.arange(-1.0, 1.01, 0.25):
                fr = aligned(f, wc, shift)
                d = np.abs(m - fr[None]).sum((1, 2)) / (m.sum((1, 2)) + fr.sum())
                better = d < best
                best_shift[better] = shift
                best = np.minimum(best, d)
            score = -best - WIDTH_COST * abs(wf - wc)
            for i in np.argsort(-score)[:6]:
                found.append((score[i], by_width[wc][i], wc, best_shift[i]))
        found.sort(key=lambda x: -x[0])
        close = [x for x in found if x[0] > found[0][0] - TIE]
        if len(close) == 1:
            return close[0][1]
        rows = [(shapes[x[1]], aligned(f, x[2], x[3])) for x in close]
        wmax = max(c.shape[1] for c, _ in rows)
        pad = lambda a: np.pad(a, ((0, 0), (0, wmax - a.shape[1])))
        cs = np.stack([pad(c) for c, _ in rows])
        diff = (cs.max(0) - cs.min(0)) > 0.3
        d = [np.abs(pad(c) - pad(fr))[diff].sum() / max(1, diff.sum()) for c, fr in rows]
        return close[int(np.argmin(d))][1]

    for s in (1.85, 2.16, 2.5):
        wrong = []
        for n in names:
            m = crisp(n, font)
            h, w = m.shape
            rgb = np.zeros((h + 1, w + 1, 3))
            rgb[:] = (73, 64, 52)
            shadow = np.zeros_like(m)
            shadow[1:, 1:] = m[:-1, :-1]
            rgb[:h, :w][shadow] = (0, 0, 0)
            rgb[:h, :w][m] = (255, 152, 31)
            big = Image.fromarray(rgb.astype(np.uint8)).resize((int((w + 1) * s), int((h + 1) * s)), Image.BILINEAR)
            screen = Image.new('RGB', (big.width + 20, big.height + 20), (73, 64, 52))
            screen.paste(big, (10, 10))
            mask = ink(np.array(screen))
            cols = np.where(mask.max(0) > 0.5)[0]
            f = grid(mask, cols.min() - 1, 10 + CAP_TOP * s, s, int(round((cols.max() - cols.min() + 1) / s)) + 2)
            got = read(f)
            if got != n:
                wrong.append((n, got))
        print('%.2f screen pixels a game pixel: %d of %d names misread %s' % (s, len(wrong), len(names), wrong[:20]))


if __name__ == '__main__':
    main()
