# Tools

Scripts that build the app's data files. The app doesn't need them to run or build: they're only for
updating the data (for example after a game update) and for showing how each bundled file was made.
Run them on a computer with Python 3, then copy the results into `app/src/main/assets/`.

`wiki_diff.py` shows what changed on an OSRS Wiki page since an older revision, as plain text (for the update
checker's wiki edits): `python tools/wiki_diff.py "Page title" OLD_REVISION_NUMBER`.

## Teleport Finder (`teleport-finder/`)

The steps below rebuild the data; check a few routes in the app afterwards.

Sources to download first:

```
git clone https://github.com/Skretzo/shortest-path          # teleports, transports, collision map (BSD 2-Clause)
git clone --depth 1 https://github.com/runelite/runelite    # DungeonLocation.java (BSD 2-Clause)
git clone https://github.com/Varzeki/golems-dont-die        # obstacles.gz (BSD 2-Clause)
```

| Script | Makes | Notes |
| --- | --- | --- |
| `build_collision.py` | `collision.bin` | `python3 build_collision.py shortest-path/src/main/resources/collision-map.zip collision.bin` |
| `build_dungeons.py` | `dungeons.txt` | `python3 build_dungeons.py runelite/runelite-client/src/main/java/net/runelite/client/plugins/worldmap/DungeonLocation.java dungeons.txt` |
| `build_teleports_and_walks.py` | `teleports.tsv`, `walks.txt` | `python3 build_teleports_and_walks.py shortest-path extra_walks.txt app/src/main/assets`. Its FIX, ADD, CAVES and GUESSED_WAYS lists hold the hand-checked corrections and additions: add new teleports and cave entrances there. |
| `find_closed_off_areas.py` | `extra_walks.txt` | Joins areas no teleport reaches. Needs numpy and scipy and several GB of memory; about 20 seconds. See the notes at the top of the script for the order to run things in. |

`extra_walks.txt` is kept here so the build script works without rerunning the slow analysis.

### Checking a change (`teleport-finder/test/`)

`targets.json` lists 95 places (153 map spots) used to check the Teleport Finder. `CompareRoutes.kt`
runs them against one or more versions of `walks.txt` and prints how many results are guesses and every
place whose top result changed. Build and run instructions are at the top of the file.

## Item list (`items/`)

Text only, for the DPS Calculator's Import my gear (and the item lists of loadouts saved before Gear Loadouts kept
screenshots). No pictures go into the app. No downloads needed first: the scripts read the OSRS Wiki's item tables
through the wiki's API, and RuneLite's item icons.

| Script | Makes | Notes |
| --- | --- | --- |
| `build_items.py` | `items/items.tsv`, `items/noted.tsv` | `python3 build_items.py app/src/main/assets` (from the project folder). Every item's ID, name, equipment slot and picture name from the OSRS Wiki, and noted IDs from RuneLite's item list. A minute or two. |
| `build_icons.py` | `items/canvas.tsv` | `python3 build_icons.py app/src/main/assets`, **right after** `build_items.py` (needs Pillow). Which items look exactly alike in the game, from RuneLite's item icons, which it keeps in `tools/items/icon_cache/` on this computer only (left out of Git, never in the app) so later runs only fetch new ones. About 15 minutes with an empty cache (21,000 icons), seconds after. |

## Quest Helper (`quest-helper/`)

`quest_files.py` shows, adds and replaces quests in `QuestData.kt` and `QuestGuides.kt` (the app's code folder),
from one JSON file per quest kept in `quest-helper/quests/`. Each file is written by hand from the Quest Helper
plugin's Java. `python tools/quest-helper/quest_files.py` (from the project
folder) lists its commands.

`sync_tables.py` makes `SyncTables.kt` for Bubble Sync: each quest's RuneLite ID and each diary task's place in the
Bubble Tool Sync plugin's code. Run it after adding a quest or changing a diary: `python
tools/quest-helper/sync_tables.py QUEST_HELPER_FOLDER QUEST_JAVA` (a clone of the Quest Helper plugin and RuneLite's
`Quest.java`; details at the top of the script).

## Puzzle Box Solver (`puzzle-box/`)

`python tools/puzzle-box/build_tile_fingerprints.py` (from the project folder; needs Pillow and numpy) makes
`puzzle_tiles.bin`: each puzzle's tiles as 8 x 8 average colours, read from the OSRS Wiki's solved pictures, which
are not saved. A new puzzle box only needs a new line in the script's `PUZZLES` list. `PuzzleTilesTest` checks the file.

`python tools/puzzle-box/get_test_pictures.py` downloads the same solved pictures into `puzzle-box/picture_cache/`
(in `.gitignore`: PC only, never in the app) for `PuzzleAllBoxesTest`, which draws every puzzle, shuffled, over the
owner's Troll screenshots at three brightness settings and runs the solver on them. Run it again after adding a puzzle.

## DPS Calculator gear import (`dps/`)

```
git clone https://github.com/weirdgloop/osrs-dps-calc       # GPL-3.0
cd osrs-dps-calc && git checkout <CalculatorItems.COMMIT>
```

| Script | Makes | Notes |
| --- | --- | --- |
| `build_equipment_json.py` | `dps/equipment.json` | `python3 build_equipment_json.py osrs-dps-calc equipment.json` |
| `build_gear_summaries.py` | `dps/gear_summaries.bin` | `python tools/dps/build_gear_summaries.py` (from the project folder). Every wearable item's icon (RuneLite's, from `tools/items/icon_cache/` or downloaded) as 9 x 8 colour squares (each square's colour, and how much of it is item, outline and shadow), for Import my gear, which keeps no item pictures. The owner's limit is 9 x 8 at the most. Run it after the item lists change (`tools/items/`). `GearImportTest` checks it on the owner's screenshots. |

If you move to a newer version of the repository, update `COMMIT` in `CalculatorItems.kt`, then rebuild `equipment.json`.

## Overload Timer (`overload/`)

`python tools/overload/build_overload_looks.py` (from the project folder; needs Pillow) makes `overload/looks.tsv`: the
two overloads' icons (Chambers of Xeric and Nightmare Zone) as 9 x 8 squares of colour, with how far off an icon may be
and still count, and the shapes of the digits, "m" and "s" in the game's small font as rows of bits. No pictures and
no font go into the app. It downloads RuneLite's item icons and small font, none of them kept, and stops if the three
Chambers overloads no longer look the same. `OverloadReaderTest` checks the result on moments of a recorded raid
(`Documents\Androiddev\overload_recordings`) and against every other potion.

## Better GE (`better-ge/`)

`py tools/better-ge/build_items.py` (from the project folder; needs Pillow and numpy) makes `ge/items.tsv` (every
tradeable item's ID, its name as the game writes it and its buy limit) and `ge/letters.tsv` (each letter of the
game's bold font as numbers: how far it moves on, and its ink per column in six bands; no font goes into the app).
It downloads the wiki's price mapping (which items trade, their buy limits), RuneLite's item names (the wiki's
names differ from the game's, like "(tablet)" added) and RuneLite's copy of the bold font, none of them kept.
Add `--check` to draw every name the way a phone shows it at three sizes and read it back (about 2 minutes): it
must say 0 misread. `GeReaderTest` checks the reader on the owner's screenshots (`Documents\Androiddev\ge_shots`).

## Mastering Mixology (`mixology/`)

`python tools/mixology/build_name_shapes.py` (from the project folder; needs Pillow and numpy) makes
`mixology/names.tsv`: each potion name's shape (its width and ink per column) written in RuneLite's copy of the game
font (`runescape.ttf`, BSD 2-Clause, downloaded at the commit in the script and not saved; no font goes into the
app). The tool reads the Potion Orders box by these shapes. The script checks every name is still told apart at
three phone sizes and stops if not. A new potion needs its name in the script's `NAMES` and in `MixologyData.kt`.
`MixologyReaderTest` checks it on the owner's screenshots.

`python tools/mixology/build_potion_summaries.py` (needs Pillow) makes `mixology/potions.tsv`: each Mixology potion's
inventory icon, without and with a cork, as 9 x 8 colour squares (the same idea as `dps/gear_summaries.bin`), from
RuneLite's item icons (`tools/items/icon_cache/` if they're there, otherwise downloaded and not saved; no pictures go
into the app). The tool's bag tags recognise the potions in your inventory by these. The item IDs are the ones the
Mastering Mixology plugin tags; the script stops if two kinds look too alike in the squares the tool compares.
`MixologyBagTest` checks it on the owner's recording.
