package com.sinat.osrsbubbletool

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit

// Your quests, levels and achievement diary tasks, as read by the Bubble Tool Sync plugin in RuneLite on a PC.
// The plugin shows them as a QR code (or text to copy); the Bubble Sync tool scans it, and the Quest Helper,
// Hunter Rumours and Teleport Finder use it to show what you can do. Nothing is sent over the internet.
class Account(
    val quests: Map<String, Int>,                           // quest name -> NOT_STARTED, IN_PROGRESS or FINISHED
    val levels: Map<String, Int>,                           // skill name -> level
    val diaries: Map<String, Map<String, List<Boolean>>>,   // region -> tier -> each task done?
    val readAt: Long,                                       // when the plugin read it (milliseconds since 1970)
    val name: String = "",                                  // the account's name in the game
    val questPoints: Int? = null,                           // the game's own total (null: add up the quests instead)
    // How many quests and miniquests you've finished, out of every one the plugin sent (so a quest the app doesn't
    // know yet still counts). null: count the app's own quest list instead (QuestBook.tally)
    val questTally: Tally? = null,
    val miniquestTally: Tally? = null
) {
    class Tally(val done: Int, val total: Int)

    companion object {
        const val NOT_STARTED = 0
        const val IN_PROGRESS = 1
        const val FINISHED = 2
    }

    fun questState(name: String): Int? = quests[name]
    fun level(skill: String): Int? = levels.entries.firstOrNull { it.key.equals(skill, ignoreCase = true) }?.value
    fun diaryTasks(region: String, tier: String): List<Boolean>? = diaries[region]?.get(tier)
}

// Reading the plugin's code: "BTS1:" and then the bytes below in base64url. The layout ("format version 1")
// is the plugin's (SyncData.java in github.com/sinat50/bubble-tool-sync), and both must match exactly:
//   1 byte format version · 4 bytes when read (seconds since 1970) · name length and name (UTF-8) ·
//   1 byte account type · 2 bytes quest points (the game's own total) · 24 skill levels · 23 diary varps (4 bytes each) · 39 Karamja varbits (1 byte each) ·
//   number of quests, their RuneLite IDs (each the difference from the one before), then their states
//   (2 bits each, first quest in the top bits). Numbers marked "varint" use 7 bits per byte, low bits first.
// No Android parts, so it's tested on the PC (SyncCodeTest).
object SyncCode {

    const val PREFIX = "BTS1:"

    // In the order the plugin sends them
    val SKILLS = listOf("Attack", "Defence", "Strength", "Hitpoints", "Ranged", "Prayer", "Magic", "Cooking",
        "Woodcutting", "Fletching", "Fishing", "Firemaking", "Crafting", "Smithing", "Mining", "Herblore", "Agility",
        "Thieving", "Slayer", "Farming", "Runecraft", "Hunter", "Construction", "Sailing")
    private const val VARPS = 23
    private const val KARAMJA_VARBITS = 39

    class BadCode(message: String) : Exception(message)

    // Reads a code into an Account. questIds: name -> RuneLite quest ID; diaryTasks: "Region|Tier" -> each task's
    // place in the code (see SyncTables). Throws BadCode if it isn't a Bubble Tool Sync code this app can read.
    // miniquestIds and partIds: which quest IDs are miniquests, and which are Recipe for Disaster's parts (not
    // counted); every other ID counts as a quest.
    fun read(text: String, questIds: Map<String, Int> = SyncTables.QUEST_IDS,
             diaryTasks: Map<String, String> = SyncTables.DIARY_TASKS,
             miniquestIds: Set<Int> = SyncTables.MINIQUEST_IDS, partIds: Set<Int> = SyncTables.QUEST_PART_IDS): Account {
        val code = clean(text)
        if (!code.startsWith("BTS")) throw BadCode("That isn't a Bubble Tool Sync code.")
        if (!code.startsWith(PREFIX)) throw BadCode("This code is from a newer Bubble Tool Sync plugin. Update the app to read it.")
        val bytes = try {
            java.util.Base64.getUrlDecoder().decode(code.removePrefix(PREFIX))
        } catch (e: IllegalArgumentException) {
            throw BadCode("The code is damaged. Scan it again.")
        }
        try {
            return unpack(bytes, questIds, diaryTasks, miniquestIds, partIds)
        } catch (e: IndexOutOfBoundsException) {
            throw BadCode("The code is cut short. Scan it again.")
        } catch (e: BadCode) {
            throw e
        } catch (e: RuntimeException) {
            // anything else a made-up code could cause: turned away like any damaged code, never a crash
            throw BadCode("The code is damaged. Scan it again.")
        }
    }

    // The game's names are at most 12 letters. A made-up code could carry a long name, or invisible characters that
    // flip or hide the text around it: those are taken out (the plugin sends the game's spaces as plain spaces).
    fun cleanName(name: String): String =
        name.filter { Character.getType(it) != Character.CONTROL.toInt() && Character.getType(it) != Character.FORMAT.toInt() }
            .trim().take(12)

    // The code without spaces or line breaks around it, or the invisible mark Windows Notepad can put at the start
    // of a file it saved (the plugin's exported file, opened and saved again)
    fun clean(text: String): String = text.trim().removePrefix("\uFEFF").trim()

    private fun unpack(b: ByteArray, questIds: Map<String, Int>, diaryTasks: Map<String, String>,
                       miniquestIds: Set<Int>, partIds: Set<Int>): Account {
        var at = 0
        fun byte() = b[at++].toInt() and 0xFF
        fun int(): Long = (0 until 4).fold(0L) { n, _ -> (n shl 8) or byte().toLong() }
        fun varint(): Int {
            var value = 0
            var shift = 0
            while (true) {
                val c = byte()
                value = value or ((c and 0x7F) shl shift)
                if (c < 0x80) return value
                shift += 7
                // a fifth byte may only add bits up to 30: anything more would make a negative or enormous number
                if (shift > 28 || (shift == 28 && (b[at].toInt() and 0xFF) > 7)) throw BadCode("The code is damaged. Scan it again.")
            }
        }

        if (byte() != 1) throw BadCode("This code is from a newer Bubble Tool Sync plugin. Update the app to read it.")
        val readAt = int() * 1000
        val nameLength = byte()
        if (at + nameLength > b.size) throw IndexOutOfBoundsException()
        val name = cleanName(String(b, at, nameLength, Charsets.UTF_8))
        at += nameLength
        byte()   // account type (ironman and so on): not used yet
        val questPoints = (byte() shl 8) or byte()
        val levels = SKILLS.associateWith { byte() }
        val varps = LongArray(VARPS) { int() }
        val karamja = IntArray(KARAMJA_VARBITS) { byte() }

        val count = varint()
        // every quest takes at least one byte for its ID: a code claiming more quests than it has bytes is damaged
        if (count > b.size - at) throw BadCode("The code is damaged. Scan it again.")
        val ids = IntArray(count)
        var id = 0
        for (i in 0 until count) { id += varint(); ids[i] = id }
        val stateOf = HashMap<Int, Int>()
        for (i in 0 until count) stateOf[ids[i]] = (b[at + i / 4].toInt() shr (6 - 2 * (i % 4))) and 3
        if (at + (count + 3) / 4 != b.size) throw BadCode("The code is damaged. Scan it again.")

        // Quests by the app's names (a quest the plugin's RuneLite doesn't know yet is left out: "not known")
        val quests = HashMap<String, Int>()
        for ((questName, questId) in questIds) stateOf[questId]?.let { quests[questName] = it }

        // Quests and miniquests done, counted from every ID in the code (it holds every quest the plugin's
        // RuneLite knows, so a brand-new quest counts here before the app has its guide)
        var questsDone = 0; var questsTotal = 0; var miniDone = 0; var miniTotal = 0
        for ((questId, state) in stateOf) {
            when (questId) {
                in partIds -> {}
                in miniquestIds -> { miniTotal++; if (state == Account.FINISHED) miniDone++ }
                else -> { questsTotal++; if (state == Account.FINISHED) questsDone++ }
            }
        }

        // Each diary task: "p<varp>.<bit>" is that bit of that varp; "k<varbit>.<n>" is that Karamja varbit
        // reaching n; "-" isn't known (counted as not done)
        val diaries = HashMap<String, HashMap<String, List<Boolean>>>()
        for ((key, places) in diaryTasks) {
            val region = key.substringBefore('|')
            val tier = key.substringAfter('|')
            diaries.getOrPut(region) { HashMap() }[tier] = places.split(' ').map { place ->
                val a = place.drop(1).substringBefore('.').toIntOrNull()
                val n = place.substringAfter('.').toIntOrNull()
                when {
                    a == null || n == null -> false
                    place[0] == 'p' -> a < VARPS && (varps[a] shr n) and 1L == 1L
                    place[0] == 'k' -> a < KARAMJA_VARBITS && karamja[a] >= n
                    else -> false
                }
            }
        }
        return Account(quests, levels, diaries, readAt, name, questPoints,
            Account.Tally(questsDone, questsTotal), Account.Tally(miniDone, miniTotal))
    }
}

// The scanned code, kept on the phone (it's small: about 600 letters). Shared by every tool that uses it.
class AccountSync(context: Context) {

    companion object {
        // A message from the file chooser for the Bubble Sync window, shown when it comes back ("That file couldn't
        // be read")
        @Volatile var notice: String? = null
    }

    private val prefs = context.getSharedPreferences("account_sync", Context.MODE_PRIVATE)

    // The code last scanned, read once and kept in memory (the screens ask for it several times per redraw)
    private var memo: Account? = null
    private var memoCode: String? = null
    val cached: Account?
        get() {
            val code = prefs.getString("code", null) ?: return null
            if (code == memoCode) return memo
            memoCode = code
            memo = try { SyncCode.read(code) } catch (e: SyncCode.BadCode) { null }
            return memo
        }

    // Saves a scanned or pasted code. Gives the account, or throws SyncCode.BadCode (nothing saved).
    fun save(text: String): Account {
        val account = SyncCode.read(text)
        prefs.edit { putString("code", SyncCode.clean(text)) }
        return account
    }

    fun forget() = prefs.edit { remove("code") }

    // Changes whenever a different code is saved: tools compare it to redraw when they're opened again
    val state: String get() = prefs.getString("code", "") ?: ""
}

// The little tag shown by the tools that use your account: "Synced" in green with a drawn tick, or a quiet grey "Not synced"
// outline (not syncing isn't a mistake: many players never do). Tapping it opens the Bubble Sync tool.
object SyncBadge {

    fun view(context: Context, sync: AccountSync, onClick: (() -> Unit)?): View = TextView(context).apply {
        val d = context.resources.displayMetrics.density
        val ok = sync.cached != null
        // (a drawn tick in the writing, the app's font, and square corners like every other box)
        text = if (ok) android.text.SpannableString("  Synced").apply {
            val tick = StrokeIcon(Icons.path("check"), Color.WHITE).apply { setBounds(0, 0, (13 * d).toInt(), (13 * d).toInt()) }
            setSpan(android.text.style.ImageSpan(tick, android.text.style.DynamicDrawableSpan.ALIGN_BASELINE), 0, 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else "Not synced"
        textSize = 12f
        setTextColor(if (ok) Color.WHITE else Palette.MUTED)
        typeface = Ui(context).font(700)
        gravity = Gravity.CENTER
        setPadding((8 * d).toInt(), (3 * d).toInt(), (8 * d).toInt(), (3 * d).toInt())
        background = GradientDrawable().apply {
            if (ok) setColor(Palette.TAG_GREEN) else setStroke(d.toInt().coerceAtLeast(1), Palette.MUTED)
            cornerRadius = Ui.CORNER * d
        }
        if (onClick != null) {
            setOnClickListener { onClick() }
            tapTaller(this)
        }
    }

    // The tag is drawn small, but taps reach it as on a button of the app's smallest tap size (44 dp tall): the row
    // it's in, or if that row is too short the row's own parent, hands it the taps just above and below it. So
    // nothing around it has to move to make room. Worked out again after every layout, as rows move.
    private fun tapTaller(tag: View) {
        var host: ViewGroup? = null
        var given: TouchDelegate? = null
        val area = Rect()
        val fit = ViewTreeObserver.OnGlobalLayoutListener {
            val grow = ((Ui.TAP_SIZE * tag.resources.displayMetrics.density).toInt() - tag.height + 1) / 2
            var into = tag.parent as? ViewGroup ?: return@OnGlobalLayoutListener
            if (grow <= 0 || tag.width == 0) return@OnGlobalLayoutListener
            var left = tag.left
            var top = tag.top
            // up to two levels, to the first one tall enough (never a scrolling one: what's in it moves as it scrolls)
            var steps = 0
            while (steps++ < 2 && (top - grow < 0 || top + tag.height + grow > into.height)) {
                val up = into.parent as? ViewGroup ?: break
                if (up is ScrollView) break
                left += into.left
                top += into.top
                into = up
            }
            val now = Rect(left, top - grow, left + tag.width, top + tag.height + grow)
            if (into === host && now == area && into.touchDelegate === given) return@OnGlobalLayoutListener
            host?.let { if (it.touchDelegate === given) it.touchDelegate = null }
            area.set(now)
            host = into
            given = TouchDelegate(now, tag).also { into.touchDelegate = it }
        }
        tag.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnGlobalLayoutListener(fit) }
            override fun onViewDetachedFromWindow(v: View) {
                v.viewTreeObserver.removeOnGlobalLayoutListener(fit)
                host?.let { if (it.touchDelegate === given) it.touchDelegate = null }
                host = null; given = null
            }
        })
    }

    // The tag at the end of a row, after `first` (a heading, or a row of choices), so it never needs a row of its own
    fun beside(context: Context, sync: AccountSync, first: View, onClick: (() -> Unit)?): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(view(context, sync, onClick), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = (8 * context.resources.displayMetrics.density).toInt() })
    }
}

// What Bubble Sync's two screens share: the camera (SyncScanActivity) and the file chooser (SyncFileActivity)
object SyncScreens {
    const val EXTRA_FROM_BUBBLE = "from_bubble"   // opened from the bubble's Bubble Sync window (not the main screen)

    // Saves the account from a scanned code or a file's text and says so. Throws SyncCode.BadCode (nothing saved).
    fun save(screen: Activity, text: String) {
        val account = AccountSync(screen).save(text)
        Toast.makeText(screen, "Synced " + account.name.ifEmpty { "your account" }, Toast.LENGTH_SHORT).show()
    }

    // The screen is closing (done or not): bring the bubble's Bubble Sync window back, if that's where it was opened
    // from (from the app's main screen, that screen is simply back in front)
    fun closing(screen: Activity) {
        if (screen.isFinishing && screen.intent.getBooleanExtra(EXTRA_FROM_BUBBLE, false) && BubbleService.isRunning) {
            screen.startService(Intent(screen, BubbleService::class.java).setAction(BubbleService.ACTION_SYNC_SCAN_DONE))
        }
    }
}
