package com.sinat.osrsbubbletool

import android.content.Context
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.edit
import com.sinat.osrsbubbletool.QuestSolvers as S

// The screens for the puzzle solvers where you enter what you see. What you've entered is kept
// while the bubble is running, so you can close the window and come back to it.
class QuestSolverViews(private val context: Context, private val refresh: () -> Unit) {

    companion object {
        // What's been entered is kept here, not in the tool, so it outlives the tools being rebuilt when dark mode or
        // the text size changes (the bubble lets it go when it closes: forget). Used on the main thread only.
        private val choices = HashMap<String, Int>()          // which option is picked in each question
        private val texts = HashMap<String, String>()         // what's typed in each box
        private val keyReadings = ArrayList<S.Reading>()
        private val mageReadings = ArrayList<S.Reading>()

        // The bubble closed: start fresh next time
        fun forget() {
            choices.clear(); texts.clear(); keyReadings.clear(); mageReadings.clear()
        }
    }

    private val prefs = context.getSharedPreferences(QuestHelperTool.PREFS, Context.MODE_PRIVATE)

    private val ui = Ui(context)
    private fun dp(v: Int) = ui.dp(v)

    // Adds the solver's questions and answer to the page
    // (every solver must be listed here: the build stops if one is missing)
    fun build(solver: QuestPuzzles.Solver, column: LinearLayout) {
        when (solver) {
            QuestPuzzles.Solver.POTION -> potion(column)
            QuestPuzzles.Solver.DICE -> dice(column)
            QuestPuzzles.Solver.CRYPT -> crypt(column)
            QuestPuzzles.Solver.TOMB -> tomb(column)
            QuestPuzzles.Solver.METAL_DOOR -> metalDoor(column)
            QuestPuzzles.Solver.HOD_CHEST -> hodChest(column)
            QuestPuzzles.Solver.BAXTORIAN -> baxtorian(column)
            QuestPuzzles.Solver.SINS_GRID -> sinsGrid(column)
            QuestPuzzles.Solver.ENCHANTED_KEY -> hotCold(column, HotColdSearch("k", S.KEY_SPOTS, S.KEY_PLACES, S.KEY_TEMPERATURES,
                keyReadings, question = "What did the key say?", found = "Dig here:", tickOff = true))
            QuestPuzzles.Solver.MAGE_ARENA -> hotCold(column, HotColdSearch("m", S.MAGE_SPOTS, S.MAGE_PLACES, S.MAGE_TEMPERATURES,
                mageReadings, question = "What did the symbol say?", found = "The boss is here:",
                note = "The bosses move about every 25 minutes, so clear the readings when you start looking for the next one."))
            QuestPuzzles.Solver.RIFT_TRACKER -> riftTracker(column)
            QuestPuzzles.Solver.CLOUD_TRACKER -> cloudTracker(column)
            QuestPuzzles.Solver.PASS_GRID -> passGrid(column)
            QuestPuzzles.Solver.DISCS -> discs(column)
            QuestPuzzles.Solver.TUMBLERS -> tumblers(column)
        }
    }

    // ---------------- Each solver ----------------

    private fun potion(c: LinearLayout) {
        c.addView(label("How does \"Cleansing fluid\" appear in the notes?", 13f, bold = true), full(8))
        val pick = choiceList(c, "potion", S.POTION_CLUES.map { it.first })
        if (pick >= 0) {
            val n = S.POTION_CLUES[pick].second
            c.addView(answer("Take fluid $n from the table (choose option $n), then use it on the refinery."), full(8))
        }
    }

    private fun dice(c: LinearLayout) {
        c.addView(label("What total did the Ethereal Fluke ask for?", 13f, bold = true), full(8))
        val pick = choiceGrid(c, "dice", (12..30).map { "$it" }, perRow = 5)
        if (pick < 0) return
        val faces = S.dice(12 + pick) ?: return
        c.addView(card {
            addView(label("Flip the dice so these faces are up:", 13f, bold = true))
            S.DICE.forEachIndexed { i, (name, _) -> addView(pairRow(name, "${faces[i]}"), full(3)) }
        }, full(8))
    }

    private fun crypt(c: LinearLayout) {
        c.addView(label("Read the story on the tomb, then answer these:", 13f, bold = true), full(8))
        c.addView(label("Who \"sat at the north of the table\"?", 12f, bold = true), full(8))
        val north = choiceGrid(c, "crypt_n", S.CRYPT_NAMES, perRow = 2)
        c.addView(label("\"…opposite the one with the ___\"", 12f, bold = true), full(8))
        val south = choiceGrid(c, "crypt_s", S.CRYPT_WEAPONS, perRow = 4)
        c.addView(label("\"The one with a/an ___ asked the…\"", 12f, bold = true), full(8))
        val west = choiceGrid(c, "crypt_w", S.CRYPT_WEAPONS, perRow = 4)
        if (north < 0 || south < 0 || west < 0) return
        val busts = S.crypt(north, south, west)
        if (busts == null) {
            c.addView(label("Those answers point to the same bust twice. Read the story again.", 12f).apply { setTextColor(Palette.BAD) }, full(8))
            return
        }
        c.addView(card {
            addView(label("Put the busts on the plinths:", 13f, bold = true))
            listOf("North", "East", "South", "West").forEachIndexed { i, side -> addView(pairRow("$side plinth", busts[i] + " bust"), full(3)) }
        }, full(8))
    }

    private fun tomb(c: LinearLayout) {
        c.addView(label("Read the north-western plaque, then pick what it says:", 13f, bold = true), full(8))
        c.addView(label("\"The ___ arrived just before…\"", 12f, bold = true), full(8))
        val a = choiceList(c, "tomb_1", S.TOMB_GODS)
        c.addView(label("\"…arrived just before the ___\"", 12f, bold = true), full(8))
        val b = choiceList(c, "tomb_2", S.TOMB_GODS)
        c.addView(label("\"To the one that arrived first, he offered ___\"", 12f, bold = true), full(8))
        val d = choiceList(c, "tomb_3", S.TOMB_ITEMS)
        c.addView(label("\"The one that was offered ___…\"", 12f, bold = true), full(8))
        val e = choiceList(c, "tomb_4", S.TOMB_ITEMS)
        if (listOf(a, b, d, e).any { it < 0 }) return
        c.addView(card {
            addView(label("Take the four emblems from the south-western plaque and put them in the urns:", 13f, bold = true))
            addView(pairRow("Northernmost urn", S.EMBLEMS[a] + " emblem"), full(3))
            addView(pairRow("Centre-north urn", S.EMBLEMS[b] + " emblem"), full(3))
            addView(pairRow("Centre-south urn", S.EMBLEMS[d] + " emblem"), full(3))
            addView(pairRow("Southernmost urn", S.EMBLEMS[e] + " emblem"), full(3))
            addView(label("Then pull the lever to the south-west.", 12f), full(6))
        }, full(8))
    }

    private fun metalDoor(c: LinearLayout) {
        c.addView(label("Read the code key in your inventory (\"It reads ____.\") and type its four letters:", 13f, bold = true), full(8))
        val result = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun update(text: String) {
            result.removeAllViews()
            if (text.length < 4) return
            val digits = S.metalDoor(text)
            if (digits == null) {
                result.addView(label("The letters are always A to I. Check the code key again.", 12f).apply { setTextColor(Palette.BAD) })
                return
            }
            result.addView(card {
                addView(label("The door's code is ${digits.joinToString("  ")}", 16f, bold = true))
                addView(label("For each number, press Up or Down until it shows, then press Enter.", 12f), full(4))
            })
        }
        c.addView(letterBox("metal_door", "e.g. IFCB") { update(it) }, full(4))
        c.addView(result, full(8))
        update(texts["metal_door"] ?: "")
    }

    private fun hodChest(c: LinearLayout) {
        c.addView(label("Read the book: take the first letter of each white word. Type the four letters in order:", 13f, bold = true), full(8))
        val result = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun update(raw: String) {
            result.removeAllViews()
            val text = raw.trim().uppercase().take(4)   // the same letters hodPositions reads
            if (text.length < 4) return
            val pos = S.hodPositions(text)
            result.addView(card {
                addView(label("Set the chest's dials to:", 13f, bold = true))
                text.forEachIndexed { i, ch ->
                    val where = if (pos[i] > 0) "$ch  (letter ${pos[i]} of 10)" else "$ch isn't on this dial: check the book again"
                    addView(pairRow("Dial ${i + 1}", where), full(3))
                }
                addView(label("Each dial's letters, in order:", 12f, bold = true), full(8))
                S.HOD_DIALS.forEachIndexed { i, d -> addView(label("Dial ${i + 1}: " + d.toList().joinToString(" "), 12f), full(1)) }
            })
        }
        c.addView(letterBox("hod_chest", "e.g. RANK") { update(it) }, full(4))
        c.addView(result, full(8))
        update(texts["hod_chest"] ?: "")
    }

    private fun baxtorian(c: LinearLayout) {
        c.addView(label("Inspect the pillars. Match each hint's words to a row below and pick the number the hint ends with. Each row is named for the pillar the item goes on, not the pillar you read the hint on. You don't need the hint \"I am not opposite the …\".", 13f, bold = true), full(8))
        val numbers = S.BAX_PILLARS.mapIndexed { i, (pillar, hint) ->
            c.addView(label("\"$hint\": item goes on the ${pillar.lowercase()} pillar", 12f, bold = true), full(8))
            choiceGrid(c, "bax_$i", listOf("1st", "2nd", "3rd", "4th", "5th", "6th"), perRow = 6) + 1
        }
        val items = S.baxtorian(numbers)
        if (items.all { it == null }) return
        c.addView(card {
            addView(label("Put on each pillar:", 13f, bold = true))
            (S.BAX_PILLARS.map { it.first } + "South east").forEachIndexed { i, pillar ->
                addView(pairRow("$pillar pillar", items[i] ?: if (i == 5) "(pick all five above)" else "—"), full(3))
            }
        }, full(8))
    }

    private fun sinsGrid(c: LinearLayout) {
        c.addView(label("Type the number beside each row (top to bottom) and under each column (left to right):", 13f, bold = true), full(8))
        val result = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun nums(key: String) = (texts[key] ?: "").split(Regex("[^0-9]+")).mapNotNull { it.toIntOrNull() }
        fun update() {
            result.removeAllViews()
            val rows = nums("sins_rows"); val cols = nums("sins_cols")
            if (rows.size < 5 || cols.size < 5) return
            val grid = S.kakurasu(rows.take(5).toIntArray(), cols.take(5).toIntArray())
            if (grid == null) {
                result.addView(label("No grid fits those numbers. Check them again.", 12f).apply { setTextColor(Palette.BAD) })
                return
            }
            result.addView(card {
                addView(label("Press the green squares:", 13f, bold = true))
                grid.forEach { row ->
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        row.forEach { on ->
                            addView(View(context).apply {
                                background = ui.box(if (on) Palette.TAG_GREEN else Palette.BG)
                            }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
                        }
                    })
                }
            })
        }
        c.addView(label("Rows:", 12f, bold = true), full(4))
        c.addView(numberBox("sins_rows", "e.g. 8 8 6 6 9") { update() }, full(2))
        c.addView(label("Columns:", 12f, bold = true), full(6))
        c.addView(numberBox("sins_cols", "e.g. 8 8 11 6 6") { update() }, full(2))
        c.addView(result, full(8))
        update()
    }

    // What one hot-and-cold search is made of: The Enchanted Key's or Mage Arena II's
    private class HotColdSearch(
        val id: String,                         // ends the names its two picks are kept under ("hc_place_k")
        val spots: List<S.Place>,               // where it can be
        val places: List<S.Place>,              // where you might be standing
        val temps: List<S.Temperature>,         // what the item can say
        val readings: MutableList<S.Reading>,   // the readings added so far
        val question: String,                   // asks what the item said
        val found: String,                      // over the one place left
        val tickOff: Boolean = false,           // places you've dug up can be ticked off (kept even if you close the app)
        val note: String? = null                // shown above the readings
    )

    // The Enchanted Key and Mage Arena II: say roughly where you are and how hot it is
    private fun hotCold(c: LinearLayout, search: HotColdSearch) {
        val readings = search.readings
        var spots = search.spots

        if (search.tickOff) {
            c.addView(label("Tick the places you've already dug up:", 13f, bold = true), full(8))
            search.spots.forEachIndexed { i, spot ->
                val found = prefs.getBoolean("key_found_$i", false)
                c.addView(pick(spot.name, found) {
                    prefs.edit { putBoolean("key_found_$i", !found) }; refresh()
                }.apply { textSize = 12f; gravity = Gravity.START or Gravity.CENTER_VERTICAL }, full(2))
            }
            spots = search.spots.filterIndexed { i, _ -> !prefs.getBoolean("key_found_$i", false) }
        }
        search.note?.let { c.addView(label(it, 12f).apply { setTextColor(Palette.MUTED) }, full(6)) }

        val placeKey = "hc_place_${search.id}"
        val tempKey = "hc_temp_${search.id}"
        c.addView(label("Add a reading: where are you, roughly?", 13f, bold = true), full(10))
        val place = choiceGrid(c, placeKey, search.places.map { it.name }, perRow = 2)
        c.addView(label(search.question, 13f, bold = true), full(8))
        val temp = choiceGrid(c, tempKey, search.temps.map { it.text }, perRow = 3)
        c.addView(button("Add this reading", GOLD) {
            if (place >= 0 && temp >= 0) {
                readings.add(S.Reading(search.places[place], search.temps[temp]))
                choices.remove(placeKey); choices.remove(tempKey)
                refresh()
            }
        }.apply { alpha = if (place >= 0 && temp >= 0) 1f else 0.5f }, full(6))

        if (readings.isNotEmpty()) {
            c.addView(label("Your readings:", 12f, bold = true), full(8))
            readings.forEach { r -> c.addView(label("• ${r.temperature.text} near ${r.place.name}", 12f), full(1)) }
            c.addView(button("Clear readings") { readings.clear(); refresh() }.apply { textSize = 12f }, full(4))
        }

        val fits = S.hotCold(spots, readings, slack = 12)
        c.addView(card {
            addView(label(when {
                readings.isEmpty() -> "It could be any of these:"
                fits.isEmpty() -> "Nothing fits every reading. Clear them and try again."
                fits.size == 1 -> search.found
                else -> "It's one of these (most likely first):"
            }, 13f, bold = true))
            fits.forEach { addView(label("• " + it.name, 13f).apply { if (fits.size == 1) setTextColor(Palette.OK) }, full(2)) }
        }, full(8))
    }

    // ---------------- Trial and error trackers (kept even if you close the app) ----------------

    // Desert Treasure II: the order of the six rune rifts
    private fun riftTracker(c: LinearLayout) =
        orderTracker(c, "rift", listOf("Earth", "Cosmic", "Death", "Nature", "Law", "Fire"))

    // Finding a hidden order by trial and error: what's been found, and what's been ruled out next
    private fun orderTracker(c: LinearLayout, key: String, runes: List<String>) {
        val order = (prefs.getString("${key}_order", "") ?: "").split(",").filter { it.isNotEmpty() }
        val wrong = (prefs.getString("${key}_wrong", "") ?: "").split(",").filter { it.isNotEmpty() }   // wrong for the next one
        fun save(o: List<String>, w: List<String>) {
            prefs.edit {
                putString("${key}_order", o.joinToString(","))
                putString("${key}_wrong", w.joinToString(","))
            }
            refresh()
        }

        c.addView(card {
            addView(label("Order found so far:", 13f, bold = true))
            addView(label(if (order.isEmpty()) "Nothing yet" else order.mapIndexed { i, r -> "${i + 1}. $r" }.joinToString("   "),
                14f, bold = true), full(3))
            if (order.isNotEmpty() && order.size < runes.size) {
                addView(label("If it resets, activate these again first, in this order.", 12f), full(4))
            }
        }, full(8))

        if (order.size >= runes.size) {
            c.addView(label("All ${runes.size} found!", 14f, bold = true).apply { setTextColor(Palette.OK) }, full(8))
        } else {
            c.addView(label("Number ${order.size + 1}: try one, then tap what happened.", 13f, bold = true), full(10))
            for (r in runes) {
                if (r in order) continue
                val isWrong = r in wrong
                c.addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label(r + if (isWrong) "  (not this one)" else "", 13f, bold = !isWrong)
                        .apply { if (isWrong) setTextColor(Palette.MUTED) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (!isWrong) {
                        addView(button("Worked", GOLD) { save(order + r, emptyList()) }.apply { textSize = 12f },
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(4) })
                        addView(button("Reset", DANGER) { save(order, wrong + r) }.apply { textSize = 12f })
                    } else {
                        // tapped Reset by mistake: put it back, without losing the order found so far
                        addView(button("Undo") { save(order, wrong - r) }.apply { textSize = 12f })
                    }
                }, full(3))
            }
            val left = runes.filter { it !in order && it !in wrong }
            if (left.size == 1) c.addView(label("It must be ${left[0]}.", 13f, bold = true).apply { setTextColor(Palette.OK) }, full(6))
        }
        c.addView(button("Start over") { save(emptyList(), emptyList()) }.apply { textSize = 12f }, full(10))
    }

    // Lunar Diplomacy: the safe path across the cloud tiles (4 wide, 8 long, north ledge to south ledge)
    private fun cloudTracker(c: LinearLayout) {
        val cells = (prefs.getString("cloud_tiles", null) ?: "0".repeat(32)).padEnd(32, '0')   // 0 unknown, 1 safe, 2 not safe
        c.addView(label("Tap a tile to mark it: once for safe (green), again for not safe (red), again to clear.", 12f), full(6))
        c.addView(label("North ledge (start)", 12f, bold = true).apply { gravity = Gravity.CENTER; setTextColor(Palette.MUTED) }, full(8))
        for (row in 0 until 8) {
            c.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                for (col in 0 until 4) {
                    val i = row * 4 + col
                    val state = cells[i]
                    addView(gridButton(when (state) { '1' -> "check"; '2' -> "close"; else -> null },
                        when (state) { '1' -> Palette.TAG_GREEN; '2' -> Palette.TAG_RED; else -> Palette.RAISED }) {
                        val next = when (state) { '0' -> '1'; '1' -> '2'; else -> '0' }
                        prefs.edit {
                            putString("cloud_tiles", cells.substring(0, i) + next + cells.substring(i + 1))
                        }
                        refresh()
                    }.apply { setPadding(0, 0, 0, 0) }, LinearLayout.LayoutParams(dp(44), dp(34)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
                }
            })
        }
        c.addView(label("South ledge (finish)", 12f, bold = true).apply { gravity = Gravity.CENTER; setTextColor(Palette.MUTED) }, full(2))
        c.addView(label("You can step south, east or west. The path never goes back north.", 12f).apply { setTextColor(Palette.MUTED) }, full(8))
        // There are only ten possible paths, so a few marks are usually enough to know the rest
        val fits = S.cloudMatches(cells)
        c.addView(card {
            when {
                fits.isEmpty() -> addView(label("None of the ten known paths fit these marks. Check them, or clear the grid.", 12f)
                    .apply { setTextColor(Palette.BAD) })
                fits.size == 1 -> {
                    addView(label("Only one path fits. Walk on the green tiles:", 13f, bold = true))
                    val path = S.CLOUD_PATHS[fits[0]]
                    for (row in 0 until 8) addView(LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                        for (col in 0 until 4) addView(View(context).apply {
                            background = ui.box(if (path[row * 4 + col] == '1') Palette.TAG_GREEN else Palette.BG)
                        }, LinearLayout.LayoutParams(dp(30), dp(22)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
                    })
                }
                else -> {
                    addView(label("${fits.size} of the 10 known paths still fit.", 13f, bold = true))
                    // tiles that are safe in every path still possible
                    val sure = (0 until 32).filter { i -> cells[i] != '1' && fits.all { S.CLOUD_PATHS[it][i] == '1' } }
                    if (sure.isNotEmpty()) addView(label("Safe for sure: " + sure.joinToString(", ") {
                        "row ${it / 4 + 1}, " + listOf("west", "middle-west", "middle-east", "east")[it % 4]
                    }, 12f), full(4))
                    val firstRow = (0 until 4).filter { col -> fits.any { S.CLOUD_PATHS[it][col] == '1' } }
                    if ((0 until 4).none { cells[it] == '1' }) addView(label("The first tile is one of: " +
                        firstRow.joinToString(", ") { listOf("west", "middle-west", "middle-east", "east")[it] }, 12f), full(4))
                }
            }
        }, full(4))
        c.addView(button("Clear the grid") { prefs.edit {
            remove("cloud_tiles")
        }; refresh() }.apply { textSize = 12f }, full(8))
    }

    // Underground Pass and Regicide: the grid of trapped squares, as you see it with north at the top (its size, the way in
    // and the lever are from the game's map). Saved for good, not just while the bubble runs: Regicide may be weeks later.
    private fun passGrid(c: LinearLayout) {
        val size = S.PASS_SIDE * S.PASS_SIDE
        val marks = prefs.getString("pass_grid", null)?.takeIf { it.length == size } ?: "0".repeat(size)   // 0 unknown, 1 safe, 2 trap
        val grid = S.passGrid(marks)
        c.addView(label("Tap a square: once for safe, twice for a trap, again to clear.", 12f), full(4))
        // (one line above the grid, so that all of it fits in the window sideways without scrolling)
        c.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(label("West: the gate", 12f, bold = true).apply { setTextColor(Palette.MUTED) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(label("North", 12f, bold = true).apply { setTextColor(Palette.MUTED); gravity = Gravity.CENTER })
            addView(label("East: start", 12f, bold = true).apply { setTextColor(Palette.MUTED); gravity = Gravity.END },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }, LinearLayout.LayoutParams(dp(S.PASS_SIDE * 50), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4); gravity = Gravity.CENTER_HORIZONTAL })
        for (row in 0 until S.PASS_SIDE) {
            c.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                for (col in 0 until S.PASS_SIDE) {
                    val i = row * S.PASS_SIDE + col
                    val state = marks[i]
                    val step = grid.path?.indexOf(i) ?: -1   // its place in the way across, once that's known
                    val icon = when { step >= 0 -> null; state == '1' -> "check"; state == '2' -> "close"; else -> null }
                    val fill = when (state) { '1' -> Palette.TAG_GREEN; '2' -> Palette.TAG_RED; else -> Palette.RAISED }
                    addView(gridButton(icon, fill, outline = if (i in grid.tryNext) Palette.GOLD else null) {
                        val next = when (state) { '0' -> '1'; '1' -> '2'; else -> '0' }
                        prefs.edit { putString("pass_grid", marks.substring(0, i) + next + marks.substring(i + 1)) }
                        refresh()
                    }.apply {
                        setPadding(0, 0, 0, 0)
                        if (step >= 0) text = "${step + 1}"
                    }, LinearLayout.LayoutParams(dp(44), dp(36)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
                }
            })
        }
        c.addView(card {
            when {
                grid.path != null -> {
                    addView(label("That's your way across.", 13f, bold = true))
                    addView(label("Walk the numbered squares in order, then pull the lever at the south-west corner.", 12f), full(2))
                }
                grid.tryNext.isEmpty() -> addView(label("These marks leave no way across. Check them, or clear the grid.", 12f)
                    .apply { setTextColor(Palette.BAD) })
                else -> {
                    addView(label("Try a square with a gold outline next.", 13f, bold = true))
                    addView(label("A trap hits you for 15, so keep your health above 15.", 12f), full(2))
                }
            }
        }, full(6))
        c.addView(label("Your way across is your own and never changes. It's the same in Underground Pass and Regicide, so your marks " +
            "are kept for both.", 12f), full(8))
        c.addView(label("You only ever need to go west, north or south, never diagonally, and straight west over the middle column.", 12f)
            .apply { setTextColor(Palette.MUTED) }, full(8))
        // Asks once more, as a slip would lose a path you may need weeks later
        if (marks.any { it != '0' }) {
            var sure = false
            lateinit var clear: android.widget.TextView
            clear = button("Clear the grid") {
                if (sure) { prefs.edit { remove("pass_grid") }; refresh() } else { sure = true; clear.text = "Tap again to clear it" }
            }.apply { textSize = 12f }
            c.addView(clear, full(8))
        }
    }

    // The Eyes of Glouphrie and The Path of Glouphrie: which discs make a value
    private fun discs(c: LinearLayout) {
        c.addView(label("What value do you need? Type it (the Eyes of Glouphrie shows a green number), or tap the discs " +
            "the machine shows to add them up (the Path of Glouphrie).", 13f, bold = true), full(8))
        val result = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val shown = (texts["disc_shown"] ?: "").split(",").mapNotNull { it.toIntOrNull() }
        fun target(): Int? = (texts["disc_target"] ?: "").trim().toIntOrNull() ?: shown.takeIf { it.isNotEmpty() }?.sumOf { S.DISCS[it].value }
        fun update() {
            result.removeAllViews()
            val t = target() ?: return
            val count = (choices["disc_count"] ?: 0) + 1
            val combos = S.discCombos(t, count)
            result.addView(card {
                addView(label("To make $t with $count disc" + (if (count > 1) "s" else "") + ":", 13f, bold = true))
                if (combos.isEmpty()) addView(label("No way to do it with $count disc" + (if (count > 1) "s." else "."), 12f).apply { setTextColor(Palette.BAD) })
                combos.forEach { combo -> addView(label("• " + combo.joinToString(" + ") { "${it.name} (${it.value})" }, 12f), full(2)) }
                addView(label("Swap discs at the exchanger if you don't have these.", 12f).apply { setTextColor(Palette.MUTED) }, full(6))
            })
        }
        c.addView(numberBox("disc_target", "e.g. 24") { update() }, full(2))
        c.addView(label("…or tap the discs shown:", 12f, bold = true), full(8))
        val colour = choiceGrid(c, "disc_colour", S.DISC_COLOURS, perRow = 4)
        val shape = choiceGrid(c, "disc_shape", S.DISC_SHAPES.map { it.first }, perRow = 4)
        c.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(button("Add disc", GOLD) {
                if (colour >= 0 && shape >= 0) {
                    texts["disc_shown"] = (shown + (colour * 4 + shape)).joinToString(",")
                    texts.remove("disc_target"); refresh()
                }
            }.apply { alpha = if (colour >= 0 && shape >= 0) 1f else 0.5f },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
            addView(button("Clear") { texts.remove("disc_shown"); texts.remove("disc_target"); refresh() },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }, full(4))
        if (shown.isNotEmpty()) c.addView(label("Shown: " + shown.joinToString(" + ") { "${S.DISCS[it].name} (${S.DISCS[it].value})" } +
            " = ${shown.sumOf { S.DISCS[it].value }}", 12f, bold = true), full(4))
        c.addView(label("How many discs go in the slot?", 12f, bold = true), full(8))
        choiceGrid(c, "disc_count", listOf("1", "2", "3"), perRow = 3)
        c.addView(result, full(8))
        update()
    }

    // King's Ransom: the four-tumbler lock, raising every tumbler that isn't green yet
    private fun tumblers(c: LinearLayout) {
        // saved as "1,2,1,3" (older versions saved "1213", which breaks once a height reaches 10)
        val savedHeights = prefs.getString("kr_heights", null) ?: "1,1,1,1"
        val heights = (if (',' in savedHeights) savedHeights.split(',').mapNotNull { it.trim().toIntOrNull() } else savedHeights.map { it - '0' })
            .takeIf { it.size == 4 } ?: listOf(1, 1, 1, 1)
        val green = (prefs.getString("kr_green", null) ?: "0000").map { it == '1' }.takeIf { it.size == 4 } ?: listOf(false, false, false, false)
        fun save(h: List<Int>, g: List<Boolean>) {
            prefs.edit {
                putString("kr_heights", h.joinToString(","))
                putString("kr_green", g.joinToString("") { if (it) "1" else "0" })
            }
            refresh()
        }
        c.addView(card {
            addView(label("Set the tumblers to these heights (1 = lowest), then try the lock:", 13f, bold = true))
            heights.forEachIndexed { i, h -> addView(pairRow("Tumbler ${i + 1}", if (green[i]) "$h  ✓ green, leave it" else "$h"), full(3)) }
        }, full(8))
        if (green.all { it }) {
            c.addView(label("All four are green: the lock opens!", 14f, bold = true).apply { setTextColor(Palette.OK) }, full(8))
        } else {
            c.addView(label("After trying, tap each tumbler that showed a green circle (red and blue don't matter):", 12f, bold = true), full(10))
            c.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                (0 until 4).forEach { i ->
                    addView(pick("${i + 1}", green[i]) {
                        save(heights, green.mapIndexed { j, g -> if (j == i) !g else g })
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
                }
            }, full(4))
            c.addView(button("Next try: raise the others by one", GOLD) {
                save(heights.mapIndexed { i, h -> if (green[i]) h else h + 1 }, green)
            }, full(8))
        }
        c.addView(button("Start over") { prefs.edit {
            remove("kr_heights")
            remove("kr_green")
        }; refresh() }.apply { textSize = 12f }, full(10))
    }

    // ---------------- Small building blocks ----------------

    // One option per row; tap to pick. Returns the picked index, or -1.
    private fun choiceList(c: LinearLayout, key: String, options: List<String>): Int {
        val picked = choices[key] ?: -1
        options.forEachIndexed { i, text ->
            c.addView(pick(text, i == picked) { choices[key] = i; refresh() }
                .apply { textSize = 12f }, full(3))
        }
        return picked
    }

    // Options in a grid of buttons. Returns the picked index, or -1.
    private fun choiceGrid(c: LinearLayout, key: String, options: List<String>, perRow: Int): Int {
        val picked = choices[key] ?: -1
        options.chunked(perRow).forEachIndexed { rowIndex, row ->
            c.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                row.forEachIndexed { j, text ->
                    val i = rowIndex * perRow + j
                    addView(pick(text, i == picked) { choices[key] = i; refresh() }
                        .apply { textSize = if (perRow >= 4) 11f else 12f; setPadding(dp(2), dp(7), dp(2), dp(7)) },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
                }
                repeat(perRow - row.size) { addView(View(context), LinearLayout.LayoutParams(0, 1, 1f)) }
            }, full(3))
        }
        return picked
    }

    // A box for a 4-letter code
    private fun letterBox(key: String, hint: String, onChange: (String) -> Unit) = ui.textBox(hint).apply {
        setText(texts[key] ?: "")
        textSize = 18f
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        filters = arrayOf(InputFilter.LengthFilter(4), InputFilter.AllCaps())
        addTextChangedListener(watcher { texts[key] = it; onChange(it) })
    }

    private fun numberBox(key: String, hint: String, onChange: () -> Unit) = ui.textBox(hint).apply {
        setText(texts[key] ?: "")
        textSize = 16f
        setSingleLine()
        // numbers separated by spaces
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        addTextChangedListener(watcher { texts[key] = it; onChange() })
    }

    private fun watcher(onText: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) { onText(s?.toString() ?: "") }
    }

    private fun answer(text: String) = card { addView(label(text, 14f, bold = true)) }

    private fun pairRow(a: String, b: String): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(label(a, 12f, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f))
        addView(label(b, 13f, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f))
    }

    // The answer: a lighter block in a thin ruled outline
    private fun card(fill: LinearLayout.() -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(10))
        background = ui.box(Palette.RAISED, Palette.RULE)
        fill()
    }

    private fun full(top: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private val GOLD = Ui.ButtonStyle.GOLD      // the main thing to do (a picked option uses pick)
    private val PLAIN = Ui.ButtonStyle.PLAIN
    private val DANGER = Ui.ButtonStyle.DANGER

    private fun button(text: String, style: Ui.ButtonStyle = PLAIN, onClick: () -> Unit) =
        ui.button(text, style, onClick).apply { minWidth = 0; minimumWidth = 0 }

    // An option to pick (or tick): the picked one gets the charcoal fill and a drawn tick, like every picked option
    // (gold is kept for "do this now")
    private fun pick(text: String, on: Boolean, onClick: () -> Unit) =
        button(text, PLAIN, onClick).apply { ui.pickLook(this, text, on, Palette.RAISED) }

    // A square in a grid you tap to mark: filled green or red with a drawn white tick or cross, or empty (outline: a line round it)
    private fun gridButton(icon: String?, fill: Int, outline: Int? = null, onClick: () -> Unit) = ui.text("", 13f, android.graphics.Color.WHITE, 700).apply {
        gravity = Gravity.CENTER
        ui.press(this, fill, Ui.CORNER, outline)
        if (icon != null) foreground = android.graphics.drawable.LayerDrawable(arrayOf(StrokeIcon(Icons.path(icon), android.graphics.Color.WHITE))).apply {
            setLayerSize(0, dp(16), dp(16))
            setLayerGravity(0, Gravity.CENTER)
        }
        setOnClickListener { onClick() }
    }

    private fun label(text: String, size: Float, bold: Boolean = false) = ui.text(text, size, Palette.TEXT, if (bold) 600 else 400)
}
