package io.github.nikor30.opencook.ui

import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.graphics.BitmapFactory
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import io.github.nikor30.opencook.RecipeDetail
import io.github.nikor30.opencook.RecipeCard
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.nikor30.opencook.App
import io.github.nikor30.opencook.Guide
import io.github.nikor30.opencook.Planned
import io.github.nikor30.opencook.Profile
import io.github.nikor30.opencook.Stage
import io.github.nikor30.opencook.HomeData
import io.github.nikor30.opencook.RecipeStep
import io.github.nikor30.opencook.Dish
import io.github.nikor30.opencook.Fridge
import io.github.nikor30.opencook.Tile
import io.github.nikor30.opencook.driver.Dough
import io.github.nikor30.opencook.driver.Change
import io.github.nikor30.opencook.driver.ControlError
import io.github.nikor30.opencook.driver.CookerState
import io.github.nikor30.opencook.driver.HOT_TEMP_C
import io.github.nikor30.opencook.driver.INSERT_MAX_SPEED
import io.github.nikor30.opencook.driver.Job
import io.github.nikor30.opencook.driver.KEEP_WARM_MAX_C
import io.github.nikor30.opencook.driver.KEEP_WARM_MIN_C
import io.github.nikor30.opencook.driver.MAX_SPEED_WHEN_HOT
import io.github.nikor30.opencook.driver.Notice
import io.github.nikor30.opencook.driver.Pending
import io.github.nikor30.opencook.driver.Phase
import io.github.nikor30.opencook.driver.SPEED_LEVELS
import androidx.compose.ui.graphics.Color
import java.time.LocalDate
import java.util.Calendar
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

// The values the dial steps through.
val TIMES = (5..60 step 5) + (90..600 step 30) + (660..3600 step 60) + (3900..5400 step 300) + (6000..14400 step 600) + (16200..86400 step 1800)
val TEMPS = listOf(0) + (35..150 step 5)
private val WARM = (KEEP_WARM_MIN_C..KEEP_WARM_MAX_C step 5).toList()
private val SPEEDS = (0..SPEED_LEVELS).toList()
private val DOUGHS = Dough.entries.map { it.ordinal }
private val SPEEDS_HOT = (0..MAX_SPEED_WHEN_HOT).toList()

enum class Param(val id: String, val label: String) {
    TIME("time", "Zeit"),
    TEMP("temp", "Temperatur"),
    SPEED("speed", "Stufe"),
}

val MODES = listOf("manual" to "Manuell", "keep_warm" to "Warmhalten", "knead" to "Kneten", "whisk" to "Schneebesen", "gentle" to "Klingenschutz")

/** What to put on the blades first, shown before the start. */
val INSERT_HINTS = mapOf(
    "whisk" to "Schneebesen auf die Messer stecken · höchstens Stufe 5 · Sahne gut gekühlt",
    "gentle" to "Klingenschutz auf die Messer setzen · nur mit genug Flüssigkeit, nie trocken heizen",
)

// The kitchen timer: half minutes at first, then minutes, then five at a time up to two hours.
val TIMER_STEPS = (30..300 step 30) + (360..1800 step 60) + (2100..7200 step 300)
val PRESETS = listOf("Ei weich" to 300, "Ei wachsweich" to 420, "Ei hart" to 600, "Tee" to 180)

/**
 * Eggs steamed in the pot: water below, eggs in the basket, lid on.
 * shortcut: the times are the usual ones for steaming medium eggs from the fridge over cold
 * water; they have not been cooked on this cooker yet. Correct them after the first batches.
 */
class Egg(val name: String, val seconds: Int)

val EGGS = listOf(Egg("Weich", 11 * 60), Egg("Wachsweich", 13 * 60), Egg("Hart", 15 * 60))
const val EGG_WATER_G = 500
const val EGG_WATER_MIN_G = 300 // never heat a pot that may be empty
private const val EGG_TEMP_C = 120 // keeps the water boiling: steam does the cooking
private const val EGG_SPEED = 2 // level 1: the water moves, the basket stays calm
private const val DOOR_SHOWN_MS = 90_000
const val RADIO_ALONE_MS = 45 * 60_000L // the radio goes off when nobody has been in the kitchen this long
const val REST_AFTER_MS = 120_000 // as the kitchen tablet: two minutes without anyoneL
private const val SCALE_GONE_MS = 60_000L
const val POT_MAX_G = 2200 // Xiaomi: 2.2 l bowl; shortcut: the max mark in the bowl is not checked on Bimbi yet
const val KID_MAX_SPEED = 8 // a child alone: up to level 4
private const val PREP_MIN = 15 // getting things ready before the first run
const val HOT_WARN_C = 75 // the user's choice: below this a pot is not worth a warning
private const val AUTO_MS = 5000L // a run that follows on its own starts after this
private const val PRESENT_MS = 120_000L // a touch counts as someone in the kitchen for this long
private val CAL_MIN_G = intArrayOf(200, 20, 5) // pot, lid and measuring cup weigh at least this
private const val LID_JUMP_G = 30 // the weight moves this much within two seconds: the lid is open

/** Something that scrolls: what is in it stays together for the knob, wherever it is scrolled to. */
class Pane {
    var y = 0f
}

/** Something the knob can land on. */
class Spot(val layer: String, val pane: Pane?, val click: () -> Unit) {
    var x = 0f
    var y = 0f
    var host: String? = null // a button inside a tile: the knob reads it in that tile's row
}

/**
 * What the screen shows and what a touch or the knob does with it. Lives as long as the app, so
 * the activity can come and go.
 */
class Panel(private val app: App) {
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor() // commands wait for the cooker's answer
    private val net = Executors.newSingleThreadExecutor() // the OpenCook server

    var state by mutableStateOf(CookerState())
        private set
    var pending by mutableStateOf<Pending?>(null)
        private set
    var notice by mutableStateOf<Notice?>(null)
        private set
    var home by mutableStateOf<HomeData?>(null)
        private set
    var step by mutableStateOf<RecipeStep?>(null)
        private set
    var now by mutableLongStateOf(System.currentTimeMillis())
        private set
    val flipped = mutableStateMapOf<String, Boolean>() // tiles pressed just now, until the truth arrives

    // What is set up for the next run …
    var mode by mutableStateOf("manual")
        private set
    private val draft = mutableStateMapOf(Param.TIME to 300, Param.TEMP to 0, Param.SPEED to 0)
    private var draftReverse by mutableStateOf(false)
    private var draftName: String? = null

    // … and changes to the running one that are not sent yet.
    private val edits = mutableStateMapOf<Param, Int>()
    private var editReverse by mutableStateOf<Boolean?>(null)

    var sel by mutableStateOf(Param.TIME) // what the dial shows
        private set

    /** The dial shows [p] and the knob turns it: both always mean the same value. */
    fun pick(p: Param) {
        sel = p
        stand(p.id)
    }

    var error by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var cookOpen by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)

    /** The small sheets: "timer", "scale", "hoto", "music", "radio", "sony", "dish", "fridge" or "recipes". */
    var tool by mutableStateOf<String?>(null)
        private set

    val radio get() = app.radio
    val sony get() = app.sony
    val hoto get() = app.hoto

    private var scaleGone: Long? = null // the sheet the scale opened goes once the scale has been asleep for a while

    /** The kitchen scale was switched on: its page comes up at once, unless a recipe is being cooked step by step. */
    fun scaleAwake(on: Boolean) {
        if (!on) {
            if (tool == "hoto") scaleGone = System.currentTimeMillis()
            return
        }
        scaleGone = null
        if (guide != null || "hoto" in hidden) return
        settingsOpen = false
        open("hoto")
        stir()
    }

    private fun scaleTick() {
        if (tool != "hoto") return
        if (hoto.linked && ticks % 10 == 0 && hoto.weighing.active(now)) hoto.ping()
        if (scaleGone?.let { now - it > SCALE_GONE_MS } == true) open(null)
    }

    fun open(what: String?) {
        tool = what
        scaleGone = null
        if (what == "smart") smartWeigh = null
        app.cooker.fast = what == "scale" || what == "timer" || what == "smart" // someone is watching the weight
    }

    // ---------- values ----------

    // Read through these, a jittering scale does not redraw the whole screen five times a second.
    val phase by derivedStateOf { state.phase }
    val reachable by derivedStateOf { state.reachable }
    val weight by derivedStateOf { state.weightG }
    val job: Job? by derivedStateOf { state.job.takeIf { state.active } }

    /** How warm the room looks, 0–1: it follows the pot while something is heated. */
    val heat by derivedStateOf { if (job?.tempC != null) ((state.tempC - 30) / 70f).coerceIn(0.15f, 1f) else 0f }
    val runMode get() = job?.mode ?: mode
    val reverse get() = editReverse ?: job?.reverse ?: draftReverse
    /** The dough that is kneaded or set up; null in every other mode. */
    val dough get() = if (runMode == "knead") job?.dough ?: Dough.entries[draft.getValue(Param.SPEED)] else null
    fun label(p: Param) = if (p == Param.SPEED && dough != null) "Teig" else p.label
    val edited get() = edits.isNotEmpty()

    /** The values a setting may take right now; null = fixed by the programme. */
    fun values(p: Param): List<Int>? = when {
        p == Param.TIME -> TIMES
        runMode == "knead" -> if (p == Param.SPEED && job == null) DOUGHS else null // here the "speed" is the kind of dough
        runMode == "clean" -> null
        p == Param.TEMP -> if (runMode != "keep_warm") TEMPS else if (job == null) WARM else null // running, only its time can change
        runMode == "keep_warm" -> null
        else -> (if (value(Param.TEMP) > HOT_TEMP_C) SPEEDS_HOT else SPEEDS).filter { it <= (INSERT_MAX_SPEED[runMode] ?: SPEED_LEVELS) }
    }

    /** An unsent edit, else the running job, else what is set up. */
    fun value(p: Param): Int {
        edits[p]?.let { return it }
        val j = job ?: return draft.getValue(p)
        return when (p) {
            Param.TIME -> if (phase == Phase.LOCKING) j.durationS else state.remainingS ?: j.durationS
            Param.TEMP -> j.tempC ?: 0
            Param.SPEED -> j.speedLevel ?: 0
        }
    }

    /** True while the time shown is the countdown, not a value being set. */
    val countsDown get() = job != null && Param.TIME !in edits && state.remainingS != null

    private fun index(p: Param, list: List<Int>) = list.indices.minBy { abs(list[it] - value(p)) }

    fun fraction(p: Param): Float {
        val list = values(p) ?: return 0f
        return if (list.size > 1) index(p, list) / (list.size - 1f) else 0f
    }

    private fun set(p: Param, i: Int) {
        val list = values(p) ?: return
        if (phase == Phase.LOCKING || phase == Phase.DONE || phase == Phase.ERROR) return // the dial shows something else
        val at = i.coerceIn(0, list.lastIndex)
        if (at == index(p, list)) return
        put(p, list[at])
        // Hot food must not be thrown around: the speed follows the limit.
        if (p == Param.TEMP && list[at] > HOT_TEMP_C && value(Param.SPEED) > MAX_SPEED_WHEN_HOT) put(Param.SPEED, MAX_SPEED_WHEN_HOT)
    }

    private fun put(p: Param, v: Int) {
        if (job != null) {
            edits[p] = v
            main.removeCallbacks(flush)
            main.postDelayed(flush, 700) // send once the hand has stopped
        } else {
            draft[p] = v
            if (p == Param.SPEED && mode == "knead") draft[Param.TIME] = Dough.entries[v].seconds
        }
    }

    fun step(p: Param, delta: Int) {
        val list = values(p) ?: return
        set(p, index(p, list) + delta)
    }

    fun setFraction(p: Param, f: Float) {
        pick(p)
        val list = values(p) ?: return
        set(p, (f.coerceIn(0f, 1f) * list.lastIndex).roundToInt())
    }

    fun choose(m: String) {
        if (job != null || m == mode) return
        if (mode == "knead") draft[Param.SPEED] = 0 // was a dough, not a speed
        mode = m
        draftName = null
        when (m) {
            "keep_warm" -> draft += mapOf(Param.TEMP to 70, Param.SPEED to 0, Param.TIME to 1800)
            "knead" -> draft += mapOf(Param.TEMP to 0, Param.SPEED to 0, Param.TIME to 180)
            // Cream: cold, level 3,5, about three minutes, then watch it.
            "whisk" -> {
                draft += mapOf(Param.TEMP to 0, Param.SPEED to 7, Param.TIME to 180)
                draftReverse = false
            }
            // Simmering in liquid, stirred slowly backwards: stews, rice pudding, sous-vide.
            "gentle" -> {
                draft += mapOf(Param.TEMP to 95, Param.SPEED to 1, Param.TIME to 1800)
                draftReverse = true
            }
            else -> {
                draft[Param.TEMP] = 0
                draftReverse = false
            }
        }
        pick(Param.TIME)
    }

    fun toggleReverse() {
        if (job != null) {
            editReverse = !reverse
            main.removeCallbacks(flush)
            main.postDelayed(flush, 400)
        } else {
            draftReverse = !draftReverse
        }
    }

    /** Take over what a recipe step asks for; starting stays a press on the screen. */
    fun load(step: RecipeStep) {
        val wanted = step.job ?: return
        if (job != null) return
        choose("manual")
        draft += mapOf(
            Param.TIME to wanted.durationS,
            Param.TEMP to (wanted.tempC ?: 0),
            Param.SPEED to (wanted.speedLevel ?: 0),
        )
        draftReverse = wanted.reverse
        draftName = wanted.name
        cookOpen = true
    }

    private fun draftJob(): Job {
        val time = draft.getValue(Param.TIME)
        val temp = draft.getValue(Param.TEMP)
        val speed = draft.getValue(Param.SPEED)
        return when (mode) {
            "keep_warm" -> Job("keep_warm", time, temp, name = "Warmhalten")
            "knead" -> Job("knead", time, name = "Kneten", dough = Dough.entries[speed])
            "whisk", "gentle" -> Job(mode, time, temp.takeIf { it > 0 }, speed.takeIf { it > 0 }, draftReverse && speed > 0, draftName ?: MODES.first { it.first == mode }.second)
            else -> Job("manual", time, temp.takeIf { it > 0 }, speed.takeIf { it > 0 }, draftReverse && speed > 0, draftName ?: "Manuell")
        }
    }

    val startProblem: String
        get() = when {
            phase == Phase.OFFLINE -> "Der Kochroboter antwortet nicht"
            (mode == "manual" || mode in INSERT_MAX_SPEED) && draft[Param.TEMP] == 0 && draft[Param.SPEED] == 0 -> "Temperatur oder Stufe wählen"
            else -> ""
        }

    // ---------- commands: a touch on this screen is someone at the cooker ----------

    private val clearError = Runnable { error = "" }
    private var waiting = 0 // commands not answered yet
    @Volatile private var stops = 0 // a stop drops every command that was still waiting before it

    private fun act(what: String, always: Boolean = false, stop: Boolean = false, done: () -> Unit = {}, block: () -> Unit) {
        if (busy && !always) return
        Log.i("OpenCook", "$what on the screen (knob: $ring)") // a trace of what was pressed here
        val mine = if (stop) ++stops else stops
        waiting++
        busy = true
        error = ""
        work.execute {
            val problem = try {
                if (mine == stops) block()
                null
            } catch (e: ControlError) {
                e.message
            } catch (e: Exception) {
                "Der Kochroboter antwortet nicht"
            }
            main.post {
                busy = --waiting > 0
                if (problem != null) {
                    error = problem
                    if (layer != "cook") app.control.show("Bimbi", problem, 8) // only that sheet has a line for it
                    main.removeCallbacks(clearError)
                    main.postDelayed(clearError, 6000)
                }
                done()
                sync()
            }
        }
    }

    private val flush: Runnable = object : Runnable {
        override fun run() {
            if (job == null) return
            if (busy || phase == Phase.LOCKING) { // silent while the lid locks
                main.postDelayed(this, 300)
                return
            }
            val sent = edits.toMap()
            val turn = editReverse
            if (sent.isEmpty() && turn == null) return
            val change = Change(sent[Param.TIME], sent[Param.TEMP], sent[Param.SPEED], turn)
            if (childNow && ((change.tempC ?: 0) > HOT_TEMP_C || (change.speedLevel ?: 0) > KID_MAX_SPEED)) {
                edits.clear() // a child may not turn it up alone
                editReverse = null
                askParent("Heißer oder schneller nur mit den Eltern") { act("adjust") { app.cooker.adjust(change) } }
                return
            }
            act("adjust", done = {
                sent.forEach { (p, v) -> if (edits[p] == v) edits.remove(p) } // keep what was turned meanwhile
                if (editReverse == turn) editReverse = null
            }) { app.cooker.adjust(change) }
        }
    }

    fun start() {
        val job = draftJob()
        parentFor(job) { act("start") { app.cooker.start(job) } }
    }
    fun pause() = act("pause") { app.cooker.pause() }
    fun resume() = parentFor(job) { act("resume") { app.cooker.resume() } }
    fun stop() = act("stop", always = true, stop = true) { app.control.stop() } // stopping never waits behind other commands
    fun tare() = act("tare") { app.cooker.tare() }
    fun reject() = app.control.reject()
    fun dismiss() = app.control.dismiss()

    fun confirm() {
        val asked = pending ?: return
        parentFor(asked.job ?: asked.change?.let { Job("manual", 1, it.tempC, it.speedLevel) } ?: job) {
            open(null)
            settingsOpen = false
            cookOpen = true
            act("confirm") { app.control.confirm(asked) }
        }
    }

    /** False, with a word on the screen, while a run is on that a new recipe would cover up. */
    private fun free(): Boolean {
        if (job == null) return true
        app.control.show("Bimbi kocht gerade", "Erst den laufenden Kochvorgang beenden.", 8)
        return false
    }

    // ---------- the kitchen timer: runs on its own, whatever the cooker does ----------

    var timerSet by mutableIntStateOf(app.prefs.getInt("timer_set", 420))
        private set
    var timerEnd by mutableStateOf<Long?>(null)
        private set
    var timerName by mutableStateOf("")
        private set
    var alarm by mutableStateOf<String?>(null) // what has just run out; rings until someone answers
        private set
    val timerLeft: Int? get() = timerEnd?.let { ((it - now + 999) / 1000).toInt().coerceAtLeast(0) }
    private var rings = 0

    private val bell: Runnable = object : Runnable {
        override fun run() {
            if (alarm == null) return
            app.attention(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 900, loud = true)
            if (rings++ < 60) main.postDelayed(this, 2000) // two minutes, then it only stays on the screen
        }
    }
    private val ringer = Runnable {
        timerEnd = null
        app.prefs.edit().remove("timer_end").apply()
        alarm = timerName.ifEmpty { "Timer" }
        tell("${alarm} ist abgelaufen")
        rings = 0
        bell.run()
    }

    init {
        // A timer survives a restart of the app.
        val end = app.prefs.getLong("timer_end", 0)
        val left = end - System.currentTimeMillis()
        if (end > 0) {
            timerName = app.prefs.getString("timer_name", "")!!
            if (left > 0) timerEnd = end
            if (left > -600_000) main.postDelayed(ringer, maxOf(0, left)) else app.prefs.edit().remove("timer_end").apply()
        }
    }

    fun timerStep(delta: Int) {
        if (timerEnd != null) return
        val at = TIMER_STEPS.indices.minBy { abs(TIMER_STEPS[it] - timerSet) }
        timerSet = TIMER_STEPS[(at + delta).coerceIn(0, TIMER_STEPS.lastIndex)]
        timerName = ""
    }

    fun timerFraction(f: Float) {
        if (timerEnd != null) return
        timerSet = TIMER_STEPS[(f.coerceIn(0f, 1f) * TIMER_STEPS.lastIndex).roundToInt()]
        timerName = ""
    }

    fun timerPick(name: String, seconds: Int) {
        if (timerEnd != null) return
        timerSet = seconds
        timerName = name
    }

    fun timerStart() {
        val end = System.currentTimeMillis() + timerSet * 1000L
        Log.i("OpenCook", "timer ${clock(timerSet)} on the screen (knob: $ring)")
        timerEnd = end
        now = System.currentTimeMillis()
        app.prefs.edit().putLong("timer_end", end).putInt("timer_set", timerSet).putString("timer_name", timerName).apply()
        main.removeCallbacks(ringer)
        main.postDelayed(ringer, timerSet * 1000L)
    }

    /** Stops a running timer and silences one that rings. */
    fun timerStop() {
        timerEnd = null
        alarm = null
        main.removeCallbacks(ringer)
        main.removeCallbacks(bell)
        app.prefs.edit().remove("timer_end").apply()
    }

    // ---------- eggs in the pot ----------

    var egg by mutableIntStateOf(1)

    val eggProblem: String
        get() = when {
            phase == Phase.OFFLINE -> "Der Kochroboter antwortet nicht"
            job != null -> "Der Kochroboter ist gerade beschäftigt"
            weight < EGG_WATER_MIN_G -> "Erst das Wasser einfüllen"
            else -> ""
        }

    fun startEggs() {
        if (eggProblem.isNotEmpty()) return
        val wanted = EGGS[egg]
        open(null)
        cookOpen = true
        if (childNow) return askParent("Eier kochen mit 120 °C nur mit den Eltern") { childUnlocked = true; startEggs(); childUnlocked = false }
        act("start eggs") { app.cooker.start(Job("manual", wanted.seconds, EGG_TEMP_C, EGG_SPEED, name = "Eier ${wanted.name.lowercase()}")) }
    }

    // ---------- music and the door, through the OpenCook server ----------

    var music by mutableStateOf<String?>(null) // the speaker the music sheet is about
        private set
    val player: Tile? get() = home?.tiles?.firstOrNull { it.id == music }
    var volumeSet by mutableStateOf<Float?>(null) // turned here, not yet confirmed by the speaker
        private set
    val volume: Float? get() = volumeSet ?: player?.volume

    private var washing = false // a dishwasher run was seen: its end is worth a signal

    /** [action]: start, abort, power, program or option; see Hub.wash. */
    fun wash(action: String, value: String = "") {
        net.execute {
            runCatching { app.hub.wash(action, value) }.onFailure { app.control.show("Geschirrspüler", "Das hat nicht geklappt.", 8) }
            main.postDelayed(::refresh, 700)
        }
    }

    private fun washed(dish: Dish?) {
        if (dish?.running == true) washing = true
        if (dish?.state != "finished" || !washing) return
        washing = false
        app.attention(ToneGenerator.TONE_CDMA_ALERT_NETWORK_LITE, 600, loud = true)
        app.control.show("Geschirrspüler fertig", "${dish.program ?: "Das Programm"} ist durch.", 600)
        tell("Der Geschirrspüler ist fertig")
    }

    /** What was asked of the fridge and not yet seen there: the action or switch, its value and when. */
    private val chills = mutableStateMapOf<String, Pair<String, Long>>()

    /** What to show for [key]: the value asked for until the fridge has it, then what it says. */
    fun chilled(key: String, real: String?): String? = chills[key]?.first ?: real

    /** [action] as in Hub.chill. The page shows the wish at once; turning on and on sends only where it ends. */
    fun chill(action: String, value: String = "") {
        val key = if (action == "switch") value else action
        val wish = when (action) {
            "switch" -> "${chilled(key, "${home?.fridge?.switches?.get(key)}") != "true"}"
            else -> value
        }
        val at = System.nanoTime()
        chills[key] = wish to at
        main.postDelayed({
            if (chills[key]?.second != at) return@postDelayed // asked again since
            net.execute {
                val sent = runCatching { app.hub.chill(action, value) }
                main.post {
                    if (sent.isFailure) {
                        chills.remove(key)
                        app.control.show("Kühlschrank", "Er hat das nicht angenommen.", 8)
                    }
                    refresh()
                }
            }
            main.postDelayed({ if (chills[key]?.second == at) chills.remove(key) }, 8000) // it did not follow: show what it says
        }, if (action == "fridge" || action == "freezer") 500 else 0)
    }

    /** Wishes the fridge has fulfilled are forgotten; its coils are worth one word when their time is up. */
    private fun cooled(fridge: Fridge?) {
        if (fridge == null) return
        val real = fridge.switches.mapValues { "${it.value}" } +
            mapOf("fridge" to "${fridge.fridge}", "freezer" to "${fridge.freezer}", "air" to fridge.air, "months" to "${fridge.coils?.months}")
        // A wish younger than a second may not be sent yet: an old answer that happens to match must not drop it.
        chills.entries.removeAll { real[it.key] == it.value.first && System.nanoTime() - it.value.second > 1_000_000_000L }
        val due = fridge.coils?.takeIf { (it.dueIn ?: 1) <= 0 }?.due ?: return
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour !in 9..19 || app.prefs.getString("coils_told", "") == due) return
        app.prefs.edit().putString("coils_told", due).apply()
        app.control.show("Kühlschrank", "Die Kühlrippen sind fällig zum Saubermachen.", 600)
        tell("Beim Kühlschrank sind die Kühlrippen fällig zum Saubermachen")
    }

    fun openMusic(id: String) {
        music = id
        volumeSet = null
        open("music")
    }

    fun media(action: String) {
        val id = music ?: return
        if (action == "play_pause") flipped[id] = !(flipped[id] ?: (player?.active == true))
        net.execute {
            runCatching { app.hub.media(id, action, null) }
            main.postDelayed(::refresh, 600)
        }
    }

    private val sendVolume = Runnable {
        val id = music
        val level = volumeSet
        if (id != null && level != null) {
            net.execute {
                runCatching { app.hub.media(id, "volume", level) }
                main.postDelayed({
                    refresh()
                    // Shown until the speaker says the same (see refresh); one that never follows gets three seconds.
                    main.postDelayed({ if (volumeSet == level) volumeSet = null }, 3000)
                }, 600)
            }
        }
    }

    fun volumeTo(level: Float) {
        if (player?.volume == null) return
        volumeSet = level.coerceIn(0f, 1f)
        main.removeCallbacks(sendVolume)
        main.postDelayed(sendVolume, 250) // send once the hand has stopped
    }

    fun volumeStep(delta: Int) {
        volumeTo((volume ?: return) + delta * 0.04f)
    }

    // ---------- the recipes on the server ----------

    var recipes by mutableStateOf<List<RecipeCard>?>(null) // null: not fetched yet
        private set
    var recipe by mutableStateOf<RecipeDetail?>(null) // the one that is open
    var recipeProblem by mutableStateOf<String?>(null)
        private set
    val pictures = mutableStateMapOf<String, ImageBitmap>()
    var recipeTurn by mutableStateOf(0) // the knob leafs through an open recipe
        private set

    // ---------- who cooks: a Mealie user, with their favourites ----------

    var profiles by mutableStateOf<List<Profile>>(emptyList())
        private set
    var profile by mutableStateOf(app.prefs.getString("profile", "")!!)
        private set
    val favorites: Set<String>? get() = profiles.firstOrNull { it.user == profile }?.favorites

    fun pickProfile(user: String) {
        if (childNow && user !in kids) return askParent("Profil wechseln") { kidFree(); pickProfile(user) }
        profile = user
        app.prefs.edit().putString("profile", user).apply()
    }

    /** Marks or unmarks a favourite of the chosen person; Mealie has the last word. */
    fun toggleFavorite(id: String) {
        val p = profiles.firstOrNull { it.user == profile } ?: return
        val fav = p.favorites ?: return
        val on = id !in fav
        fun set(to: Set<String>) {
            profiles = profiles.map { if (it.user == p.user) Profile(it.user, it.name, to) else it }
        }
        set(if (on) fav + id else fav - id)
        net.execute {
            val done = runCatching { app.hub.favorite(p.user, id, on) }
            done.exceptionOrNull()?.let { e -> main.post { set(fav); recipeProblem = e.message } }
        }
    }

    fun loadProfiles() = net.execute { runCatching { app.hub.profiles() }.onSuccess { main.post { profiles = it } } }

    fun openRecipes() {
        recipe = null
        recipeProblem = null
        open("recipes")
        loadProfiles()
        net.execute {
            val found = runCatching { app.hub.recipes() }
            main.post {
                recipes = found.getOrNull() ?: recipes ?: emptyList()
                recipeProblem = found.exceptionOrNull()?.let { "Die Rezepte sind gerade nicht erreichbar." }
                found.getOrNull()?.forEach(::want) // one by one, so that a recipe opened meanwhile does not wait for all photos
            }
        }
    }

    private val wanted = HashSet<String>()

    /** Fetches a recipe's photo the first time something wants to show it. */
    fun want(card: RecipeCard) {
        if (!card.image || card.id in pictures || !wanted.add(card.id)) return
        net.execute {
            val picture = runCatching { small(app.hub.recipeImage(card.id)) }.getOrNull()
            main.post { if (picture != null) pictures[card.id] = picture else wanted.remove(card.id) }
        }
    }

    /** Straight to one recipe, from its photo on the home screen. */
    fun openCard(card: RecipeCard) {
        openRecipes()
        showRecipe(card)
    }

    // A photo from a phone is far larger than this screen; decoded whole, a dozen would fill the memory.
    private fun small(data: ByteArray): ImageBitmap {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, size)
        val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, size.outWidth / 800) }
        return BitmapFactory.decodeByteArray(data, 0, data.size, options).asImageBitmap()
    }

    fun showRecipe(card: RecipeCard) {
        recipeProblem = null
        shopSaid = null
        net.execute {
            val found = runCatching { app.hub.recipe(card) }
            main.post {
                recipe = found.getOrNull()
                if (recipe != null) stand("recipe-text") // the knob now leafs through it
                recipeProblem = found.exceptionOrNull()?.message ?: found.getOrNull()?.problems?.joinToString(" ")?.ifBlank { null }
            }
        }
    }

    /** Opens the guided cooking of the recipe on the screen; nothing runs before a tap on "Los geht's". */
    fun cookRecipe() {
        val id = recipe?.card?.id ?: return
        if (!free()) return
        net.execute {
            val found = runCatching { app.hub.guide(id) }
            main.post {
                recipeProblem = found.exceptionOrNull()?.message
                found.onSuccess {
                    guide = it
                    baseG = 0
                    aborting = false
                    enter(-1)
                    open(null)
                }
            }
        }
    }

    // ---------- AI-Cooking: programmes that write their recipe, then cook it guided ----------

    var smartWeigh by mutableStateOf<Program?>(null) // weighs first: the scale shows what lies on it
        private set

    fun smartChoose(p: Program?) {
        smartWeigh = p?.takeIf { it.weigh != null }
        if (p == null) return
        if (!free()) {
            smartWeigh = null
            return
        }
        if (p.weigh != null) act("tare for ${p.name}", always = true) { app.cooker.tare() } else startProgram(p, 0)
    }

    fun smartGo() {
        val p = smartWeigh ?: return
        startProgram(p, weight)
    }

    private fun startProgram(p: Program, grams: Int) {
        val written = Guide.parse(p.build(grams))
        if (written.potG + grams > POT_MAX_G) {
            return app.control.show("Zu viel für den Topf", "Das wären zusammen ${number(written.potG + grams)} g, höchstens ${number(POT_MAX_G)} g passen hinein.", 10)
        }
        smartWeigh = null
        guide = written
        baseG = grams
        aborting = false
        enter(-1)
        open(null)
    }

    // ---------- child lock: what a child may not start alone needs the parents' PIN ----------

    var kidLock by mutableStateOf(app.prefs.getBoolean("kid_lock", false))
        private set
    var kids by mutableStateOf(app.prefs.getStringSet("kids", emptySet())!!.toSet())
        private set
    var pinAsk by mutableStateOf<String?>(null) // why the PIN is asked; null: it is not
        private set
    var pinTyped by mutableStateOf("")
        private set
    var pinWrong by mutableStateOf(false)
        private set
    private var afterPin: () -> Unit = {}
    private var childUnlocked = false // the parents said yes to this one start
    val pinSet get() = app.prefs.getString("kid_pin", "")!!.length == 4
    val childNow get() = kidLock && profile in kids && !childUnlocked

    fun kidBlocks(job: Job?) = job != null && childNow && job.mode != "keep_warm" &&
        ((job.tempC ?: 0) > HOT_TEMP_C || (if (job.mode == "knead") job.dough.level else job.speedLevel ?: 0) > KID_MAX_SPEED)

    private fun parentFor(job: Job?, action: () -> Unit) {
        if (!kidBlocks(job)) return action()
        askParent("Heißer als ${HOT_TEMP_C} °C oder schneller als Stufe ${level(KID_MAX_SPEED)} – nur mit den Eltern") { childUnlocked = true; action(); childUnlocked = false }
    }

    /** Asks for the PIN; without a PIN set the lock cannot hold anything back. */
    fun askParent(why: String, then: () -> Unit) {
        if (!pinSet) return then()
        pinAsk = why
        pinTyped = ""
        pinWrong = false
        afterPin = then
    }

    fun pinKey(k: String) {
        when (k) {
            "×" -> pinAsk = null
            "⌫" -> pinTyped = pinTyped.dropLast(1)
            else -> if (pinTyped.length < 4) pinTyped += k
        }
        pinWrong = false
        if (pinTyped.length == 4) {
            if (pinTyped == app.prefs.getString("kid_pin", "")) {
                pinAsk = null
                afterPin()
            } else {
                pinWrong = true
                pinTyped = ""
            }
        }
    }

    private fun kidFree() {
        childUnlocked = true
        main.post { childUnlocked = false }
    }

    /** Changes to the lock itself need the PIN once one is set. */
    fun setKidLock(on: Boolean, children: Set<String> = kids, pin: String? = null) = askParent("Kindersicherung ändern") {
        kidLock = on && (pin?.length == 4 || pinSet)
        kids = children
        app.prefs.edit().putBoolean("kid_lock", kidLock).putStringSet("kids", children).apply { if (pin?.length == 4) putString("kid_pin", pin) }.apply()
    }

    // ---------- who cannot eat what, per person ----------

    fun avoids(user: String) = app.prefs.getString("avoid_$user", "")!!.split(',').map { it.trim() }.filter { it.length >= 3 }

    fun setAvoids(user: String, text: String) = app.prefs.edit().putString("avoid_$user", text).apply()

    /** "Adrian: Nüsse" for each person whose no-go is among these ingredients. */
    fun warnings(ingredients: List<String>): List<String> = profiles.mapNotNull { p ->
        val hit = avoids(p.user).filter { word -> ingredients.any { it.contains(word, ignoreCase = true) } }
        if (hit.isEmpty()) null else "${p.name}: ${hit.joinToString(", ")}"
    }

    // ---------- today's meal plan, and when to start so it is ready at dinner ----------

    var today by mutableStateOf<List<Planned>>(emptyList())
        private set
    private var todayAt = 0L
    private var remindedFor = ""
    var dinner by mutableStateOf(app.prefs.getString("dinner", "18:30")!!)
        private set

    fun changeDinner(text: String) {
        if (!Regex("([01]?\\d|2[0-3]):[0-5]\\d").matches(text)) return
        dinner = text
        app.prefs.edit().putString("dinner", text).apply()
    }

    /** Today's planned recipe that this cooker has, with its card. */
    val planned: Pair<Planned, RecipeCard>? get() = today.firstNotNullOfOrNull { p -> recipes?.firstOrNull { it.id == p.recipeId }?.let { p to it } }

    /** Minutes of the day to start at: dinner minus the time at the cooker and 15 minutes to get ready. */
    fun startAt(card: RecipeCard): Int {
        val (h, m) = dinner.split(":").map { it.toInt() }
        return h * 60 + m - card.minutes - PREP_MIN
    }

    private fun todayTick() {
        val (plan, card) = planned ?: return
        val c = Calendar.getInstance()
        val key = "${c.get(Calendar.DAY_OF_YEAR)}:${card.id}"
        val minute = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        if (key == remindedFor || minute < startAt(card) || minute > startAt(card) + 60 || guide != null) return
        remindedFor = key
        app.attention(ToneGenerator.TONE_PROP_ACK)
        app.control.show("Zeit zum Kochen", "${plan.title} – damit es um $dinner fertig ist.", 120)
        tell("Zeit zum Kochen: ${plan.title}, damit es um $dinner fertig ist")
    }

    // ---------- the phone: only when nobody is in the kitchen ----------

    var phone by mutableStateOf(app.prefs.getBoolean("phone", true))
        private set

    fun changePhone(on: Boolean) {
        phone = on
        app.prefs.edit().putBoolean("phone", on).apply()
    }

    /** A message to the cook's phone, when the sensors say the kitchen is empty (unknown counts as there). */
    private fun tell(message: String) {
        if (!phone || home?.present != false || !app.hub.configured) return
        val who = profile
        net.execute { runCatching { app.hub.notify(who, message) } }
    }

    /** The driver's scale watch: the pot boiled down to under 40 % ([stopped]: a long run, it switched off). */
    fun dry(stopped: Boolean, leftG: Int, fillG: Int) {
        if (!stopped && waterWarned) return // the guided watch said it already
        waterWarned = true
        app.attention(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600, loud = true)
        val title = if (stopped) "Heizen gestoppt" else "Wasser fast verkocht"
        val text = "Noch etwa ${number(leftG)} g von ${number(fillG)} g im Topf."
        app.control.show(title, text + if (stopped) " Bimbi hat den langen Lauf beendet." else "", 120)
        tell("$title – noch etwa $leftG g von $fillG g im Topf")
    }

    // ---------- guided cooking: the recipe screen by screen, the cooker runs each step ----------

    var guide by mutableStateOf<Guide?>(null)
        private set
    var at by mutableIntStateOf(-1) // -1: the overview; past the last stage: finished
        private set

    /** ready: waits for a hand · running · auto: starts on its own in a moment · waiting: would, but nobody is there · stopped: on the device */
    var stagePhase by mutableStateOf("ready")
        private set
    val itemsIn = mutableStateListOf<Int>() // what of this stage is in the pot
    var weighing by mutableIntStateOf(-1) // the item the scale counts for; zeroed when it came up
        private set
    var aborting by mutableStateOf(false)
    var autoAt by mutableLongStateOf(0L)
        private set
    var lidOpen by mutableStateOf(false)
        private set
    private var lidUntil = 0L
    private val weights = ArrayDeque<Int>()
    private var remindAt = 0L
    private var lastTouch = 0L

    // What went into the pot and what boiled away, from the fixed zero of the scale (Cooker.plateG).
    // Before and after a run the lid is on, so the difference between two runs is what was added.
    private var baseG = 0 // in the pot before the guide began: what a smart programme weighed first
    var inPotG by mutableIntStateOf(0) // at the end of the last run, or the start of this one
        private set
    var addedG by mutableIntStateOf(0)
        private set
    var lostG by mutableIntStateOf(0)
        private set
    var startedG by mutableStateOf<Int?>(null) // in the pot when the first run started
        private set
    private var plateAt: Int? = null // on the plate at the end of the last run
    private var ended = IntArray(3) // in the pot, added, lost at the end of the last run: a run started twice counts once
    private var counted by mutableStateOf(false) // inPotG already holds what this stage put in: its run has started
    private var runFrom = 0 // on the plate when this run started
    private var waterWarned = false
    var sentCooked by mutableStateOf<String?>(null) // what became of telling Mealie
        private set

    /** Weighed this stage so far: confirmed items plus the one on the scale now. */
    private fun stageIn(): Int {
        val items = stage?.items ?: return 0
        return itemsIn.sumOf { items[it].grams ?: 0 } + if (weighing >= 0) maxOf(0, weight) else 0
    }

    /** About what is in the pot now: where the last run ended plus what was weighed in since. */
    val potNow get() = inPotG + if (counted) 0 else stageIn()

    /** Recalculates the guide for [people] (1–4); only before the first step. */
    fun setPeople(people: Int) {
        val g = guide ?: return
        if (at >= 0 || g.servings == null) return
        guide = Guide.parse(g.view, people)
    }

    // ---------- calibrating the scale: empty plate, then pot, lid and measuring cup one by one ----------

    var calStep by mutableIntStateOf(-1) // -1: not calibrating; 0 empty plate, 1 pot, 2 lid, 3 cup, 4 done
        private set
    private var calParts = IntArray(3)

    fun calibrate() {
        if (!free()) return
        calStep = 0
        app.cooker.fast = true
    }

    fun calibrateNext() {
        val plate = app.cooker.plateG
        when (calStep) {
            0 -> act("calibrate: empty plate", always = true, done = { if (error.isEmpty()) calStep = 1 }) { app.cooker.tare(empty = true) }
            1, 2, 3 -> {
                val part = plate - calParts.take(calStep - 1).sum()
                // The watch over long heating counts on these: a step confirmed without the part on the scale is none.
                if (part < CAL_MIN_G[calStep - 1]) return app.control.show("Waage einmessen", "Die Waage zeigt nur $part g mehr. Liegt das Teil schon drauf?", 8)
                calParts[calStep - 1] = part
                calStep += 1
                if (calStep == 4) {
                    app.prefs.edit().putInt("pot_g", calParts[0]).putInt("lid_g", calParts[1]).putInt("cup_g", calParts[2]).apply()
                    app.cooker.emptyG = calParts[0] + calParts[1]
                    app.cooker.fast = false
                }
            }
            else -> calStep = -1
        }
    }

    fun calibrateCancel() {
        calStep = -1
        app.cooker.fast = false
    }

    // ---------- screen light: a set level, raised with the light in the kitchen (lux from Home Assistant) ----------

    var lightFloor by mutableStateOf(if (app.prefs.contains("light")) app.prefs.getFloat("light", 0.45f) else null) // null: the system's
        private set
    var lightAuto by mutableStateOf(app.prefs.getBoolean("light_auto", false))
        private set
    private var luxLevel by mutableStateOf(0f)

    /** What the window asks for, 0–1; null leaves it to the system. */
    val brightness: Float? get() {
        val floor = lightFloor ?: if (lightAuto) 0.45f else return null
        return if (lightAuto) maxOf(floor, luxLevel) else floor
    }

    fun setLight(level: Float?, auto: Boolean) {
        lightFloor = level?.coerceIn(0.05f, 1f)
        lightAuto = auto
        app.prefs.edit().apply { if (lightFloor == null) remove("light") else putFloat("light", lightFloor!!) }.putBoolean("light_auto", auto).apply()
    }

    /** The calibrated weights of pot, lid and measuring cup, when the scale was calibrated. */
    val scaleParts: Triple<Int, Int, Int>? get() = app.prefs.takeIf { it.contains("pot_g") }?.let {
        Triple(it.getInt("pot_g", 0), it.getInt("lid_g", 0), it.getInt("cup_g", 0))
    }

    val stage: Stage? get() = guide?.stages?.getOrNull(at)

    // The user's rule: a run follows on its own only when someone is surely in the kitchen.
    private val presentNow get() = home?.present == true || System.currentTimeMillis() - lastTouch < PRESENT_MS

    private fun enter(i: Int) {
        at = i
        itemsIn.clear()
        counted = false
        weighing = -1
        lidOpen = false
        stagePhase = "ready"
        app.cooker.fast = guide != null // the scale is watched
        if (i >= (guide?.stages?.size ?: Int.MAX_VALUE)) reportCooked()
        val s = stage ?: return
        nextWeighed()
        if (s.auto) {
            if (presentNow) {
                countdown()
            } else {
                stagePhase = "waiting"
                remindAt = System.currentTimeMillis() + 60_000
                app.attention()
                tell("Bimbi wartet auf dich: ${s.title}")
            }
        }
    }

    private fun countdown() {
        stagePhase = "auto"
        autoAt = System.currentTimeMillis() + AUTO_MS
        app.attention(ToneGenerator.TONE_PROP_ACK)
    }

    private fun nextWeighed() {
        val items = stage?.items ?: return
        weighing = items.indices.firstOrNull { items[it].grams != null && it !in itemsIn } ?: -1
        if (weighing >= 0) act("tare for ${items[weighing].name}", always = true) { app.cooker.tare() }
    }

    fun guideBegin() {
        inPotG = baseG
        addedG = 0
        lostG = 0
        startedG = null
        plateAt = null
        ended = IntArray(3)
        sentCooked = null
        enter(0)
    }

    /** Zero the scale in the middle of weighing: the item counts from here. */
    fun guideTare() = act("tare", always = true) { app.cooker.tare() }

    /** Tick off what is not weighed; a tap on the weighed one says it is in. */
    fun toggleItem(i: Int) {
        val item = stage?.items?.getOrNull(i) ?: return
        if (item.grams != null) {
            if (i == weighing) guideGo()
            return
        }
        if (i in itemsIn) itemsIn.remove(i) else itemsIn.add(i)
    }

    /** The big button: the weighed item is in, or the stage starts, or the hand step is done. */
    fun guideGo() {
        val s = stage ?: return
        when {
            weighing >= 0 -> if (!busy) { // the scale is still being zeroed for this one: too early to say it is in
                itemsIn += weighing
                nextWeighed()
            }
            s.job == null -> enter(at + 1)
            else -> runStage()
        }
    }

    fun guideSkip() = enter(at + 1)

    /** Stops the countdown of a run that would start on its own: it then waits for a tap. */
    fun holdAuto() {
        stagePhase = "ready"
    }

    fun guideBack() {
        if (stagePhase == "running") return
        enter(maxOf(-1, at - 1))
    }

    private fun runStage() {
        val job = stage?.job ?: return
        if (busy) return
        if (kidBlocks(job)) {
            stagePhase = "ready" // no countdown behind the PIN pad
            return askParent("${job.name}: ${job.tempC ?: 0} °C, Stufe ${level(job.speedLevel ?: 0)} – nur mit den Eltern") { childUnlocked = true; runStage(); childUnlocked = false }
        }
        stagePhase = "running"
        weights.clear()
        val plate = app.cooker.plateG
        val parts = scaleParts
        val before = plateAt
        if (before == null) {
            // The first run: with a calibrated scale the pot itself tells; otherwise what was weighed.
            val cup = if (stage?.text?.contains("ohne Messbecher", true) == true) 0 else parts?.third ?: 0
            val measured = parts?.let { plate - it.first - it.second - cup }?.takeIf { it > -50 } // shortcut: a restarted MCU loses the fixed zero; then the weighed sum stands in
            inPotG = maxOf(0, measured ?: potNow)
            startedG = inPotG
            addedG = inPotG
        } else {
            val delta = plate - before
            inPotG = maxOf(0, ended[0] + delta)
            addedG = ended[1] + maxOf(0, delta)
            lostG = ended[2] + maxOf(0, -delta) // taken out by hand counts as lost
        }
        counted = true
        runFrom = plate
        waterWarned = false
        act("guide: ${job.name}", done = { if (error.isNotEmpty() && stagePhase == "running") stagePhase = "ready" }) {
            if (app.cooker.state.phase == Phase.ERROR) app.cooker.stop() // "start again" also answers the fault
            app.cooker.start(job)
        }
    }

    /** Tells Mealie that the chosen person cooked this, once at the end. */
    private fun reportCooked() {
        val g = guide ?: return
        tell("${g.title} ist fertig")
        if (g.id.startsWith("ai-")) return // written here, Mealie does not know it
        val who = profile.ifEmpty { return }
        if (sentCooked != null) return
        sentCooked = "…"
        net.execute {
            val done = runCatching { app.hub.cooked(who, g.id) }
            main.post { sentCooked = if (done.isSuccess) "In Mealie als gekocht eingetragen" else null }
        }
    }

    fun abortGuide() {
        aborting = false
        // "running" as well: the start may be on its way and there is no job yet. After it, "done" or a fault wants an answer.
        if (job != null || stagePhase == "running" || phase == Phase.DONE || phase == Phase.ERROR) stop()
        closeGuide()
    }

    /** Back from the overview to where the recipe came from. */
    fun leaveGuide() {
        val smart = guide?.id?.startsWith("ai-") == true
        closeGuide()
        open(if (smart) "smart" else "recipes")
    }

    /** The meal is on the table: the cooker need not say "done" any longer. */
    fun endGuide() {
        closeGuide()
        if (phase == Phase.DONE) stop()
    }

    fun closeGuide() {
        guide = null
        app.cooker.fast = false
    }

    fun keepWarm() {
        closeGuide()
        cookOpen = true
        act("keep warm") { app.cooker.start(Job("keep_warm", 1800, 70, name = "Warmhalten")) }
    }

    private fun guideTick() {
        if (guide == null) return
        val t = System.currentTimeMillis()
        when (stagePhase) {
            "auto" -> when {
                layer != "guide" -> autoAt = t + AUTO_MS // something is being asked on top: the countdown begins anew afterwards
                t < autoAt -> {}
                presentNow -> runStage()
                else -> {
                    stagePhase = "waiting"
                    remindAt = t
                }
            }
            "waiting" -> if (presentNow) {
                countdown()
            } else if (t >= remindAt) {
                remindAt = t + 60_000
                app.attention()
            }
            "running" -> {
                weights.addLast(app.cooker.plateG) // from the fixed zero: a tare is no jump
                if (weights.size > 3) weights.removeFirst()
                // Stirring slowly leaves the weight alone; a jump while it is hot means a hand at the lid.
                if (state.tempC >= HOT_WARN_C && state.motorRpm < 500 && weights.size == 3 && abs(weights.last() - weights.first()) > LID_JUMP_G) lidUntil = t + 8000
                // Boiling away: more than 60 % of what was in the pot is gone during this run.
                val gone = runFrom - weights.average().toInt()
                if (!waterWarned && state.tempC >= 90 && inPotG >= 300 && weights.size == 3 && gone > inPotG * 0.6) {
                    waterWarned = true
                    app.attention(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600, loud = true)
                    app.control.show("Wasser fast verkocht", "Noch etwa ${number(inPotG - gone)} g im Topf.", 60)
                    tell("Wasser fast verkocht – noch etwa ${inPotG - gone} g im Topf")
                }
            }
        }
        lidOpen = t < lidUntil
    }

    private fun guideSync(before: CookerState) {
        if (guide == null || stagePhase != "running") return
        when {
            state.phase == Phase.DONE && before.phase != Phase.DONE -> {
                val plate = app.cooker.plateG
                val gone = maxOf(0, runFrom - plate) // steam; the lid stays on during the run
                lostG += gone
                inPotG = maxOf(0, inPotG - gone)
                plateAt = plate
                ended = intArrayOf(inPotG, addedG, lostG)
                enter(at + 1)
            }
            // Out of touch for a moment is not stopped: what it did meanwhile shows when it answers again.
            !busy && (state.phase == Phase.ERROR || state.phase == Phase.IDLE && state.job == null) -> stagePhase = "stopped"
        }
    }

    var shopSaid by mutableStateOf<String?>(null) // what became of the last shopping list

    fun shop(items: List<String>) {
        if (items.isEmpty()) return
        shopSaid = "…"
        net.execute {
            val done = runCatching { app.hub.shop(items) }
            main.post { shopSaid = done.exceptionOrNull()?.message ?: if (items.size == 1) "Steht auf der Einkaufsliste" else "${items.size} Sachen stehen auf der Einkaufsliste" }
        }
    }

    fun endRecipe() {
        net.execute {
            runCatching { app.hub.endCook() }
            main.post(::refresh)
        }
    }

    var doorOpen by mutableStateOf(false)
        private set
    var doorImage by mutableStateOf<ImageBitmap?>(null)
        private set
    private var doorSince = 0L
    private var lastRung: String? = null
    private val watchDoor: Runnable = object : Runnable {
        override fun run() {
            if (!doorOpen) return
            net.execute {
                val picture = runCatching { app.hub.doorImage().let { BitmapFactory.decodeByteArray(it, 0, it.size).asImageBitmap() } }.getOrNull()
                main.post { if (picture != null) doorImage = picture }
            }
            main.postDelayed(this, 2000)
        }
    }

    fun showDoor() {
        doorSince = System.currentTimeMillis()
        if (doorOpen) return
        doorOpen = true
        watchDoor.run()
    }

    fun closeDoor() {
        doorOpen = false
        main.removeCallbacks(watchDoor)
    }

    // ---------- what the standby screen shows ----------

    /** The cooker's own tiles that are switched off: scale, timer, radio, recipes, door. */
    var hidden by mutableStateOf(app.prefs.getStringSet("hidden", emptySet())!!.toSet())
        private set

    fun toggleOwn(id: String) {
        hidden = if (id in hidden) hidden - id else hidden + id
        app.prefs.edit().putStringSet("hidden", hidden).apply()
    }

    var entities by mutableStateOf<List<Pair<String, String>>?>(null) // all Home Assistant could show; null: not fetched
        private set
    var shown by mutableStateOf<List<String>>(emptyList()) // what the core shows, in order
        private set
    var entityProblem by mutableStateOf<String?>(null)
        private set

    fun loadEntities() {
        entityProblem = null
        net.execute {
            val found = runCatching { app.hub.entities() to app.hub.shown() }
            main.post {
                found.onSuccess { (all, on) -> entities = all; shown = on }
                entityProblem = found.exceptionOrNull()?.let { "Home Assistant ist gerade nicht erreichbar." }
            }
        }
    }

    fun toggleEntity(id: String) {
        val want = if (id in shown) shown - id else shown + id
        shown = want
        net.execute {
            val done = runCatching { app.hub.show(want) }
            main.post {
                entityProblem = done.exceptionOrNull()?.message
                refresh()
            }
        }
    }

    // ---------- the radio alarm: on chosen days the radio comes on ----------

    var wakeOn by mutableStateOf(app.prefs.getBoolean("wake_on", false))
        private set
    var wakeAt by mutableIntStateOf(app.prefs.getInt("wake_at", 6 * 60 + 30)) // minutes after midnight
        private set
    var wakeDays by mutableIntStateOf(app.prefs.getInt("wake_days", 0b0011111)) // bit 0 Monday … bit 6 Sunday
        private set
    var wakeStation by mutableStateOf(app.prefs.getString("wake_station", null)) // a station's name; null: the first
        private set
    private var wokeAt = 0L // the minute it last came on, so it comes on once

    fun setWake(on: Boolean = wakeOn, at: Int = wakeAt, days: Int = wakeDays, station: String? = wakeStation) {
        wakeOn = on
        wakeAt = Math.floorMod(at, 24 * 60)
        wakeDays = days
        wakeStation = station
        app.prefs.edit().putBoolean("wake_on", on).putInt("wake_at", wakeAt).putInt("wake_days", days).putString("wake_station", station).apply()
    }

    // Looks at the clock twice a minute instead of waiting days for one delay: survives clock changes and summer time.
    private val waker: Runnable = object : Runnable {
        override fun run() {
            val time = Calendar.getInstance()
            val minute = System.currentTimeMillis() / 60_000
            if (wakeDue(wakeOn, wakeAt, wakeDays, time) && minute != wokeAt) {
                wokeAt = minute
                val station = radio.stations.firstOrNull { it.name == wakeStation } ?: radio.stations.firstOrNull()
                if (station != null && radio.station == null) {
                    Log.i("OpenCook", "radio alarm: ${station.name}")
                    radio.play(station)
                }
                lastSeen = System.currentTimeMillis() // and the screen lights up
                lastPresent = lastSeen // the alarm gets its 45 minutes, too
                asleep = false
            }
            main.postDelayed(this, 20_000)
        }
    }

    init {
        main.post(waker) // here, below the runnable: properties come to life in the order they are written
    }

    // ---------- following the cooker, the requests and the server ----------

    fun sync() {
        val before = state
        val asked = pending
        val shown = notice
        state = app.cooker.state
        pending = app.control.pending
        notice = app.control.notice
        if (job == null) {
            edits.clear()
            editReverse = null
        }
        if (state.active && !before.active) pick(Param.TIME) // a run begins: show its countdown
        if (state.phase != before.phase && layer == "cook") when (state.phase) { // the button under the knob became another one
            Phase.PAUSED -> if (focus == "pause") stand("resume")
            Phase.RUNNING, Phase.LOCKING -> if (focus == "resume") stand("pause")
            Phase.DONE, Phase.ERROR -> stand("ok")
            else -> {}
        }
        main.removeCallbacks(settle)
        main.postDelayed(settle, 120)
        val request = pending
        if (request != null && request.expiresAt != asked?.expiresAt) {
            app.attention()
            stand("no") // a stray knob press must never start anything
        }
        if (notice != null && notice?.id != shown?.id) app.attention(ToneGenerator.TONE_PROP_ACK)
        if (state.phase == Phase.DONE && before.phase != Phase.DONE) {
            app.attention(ToneGenerator.TONE_PROP_PROMPT)
            if (guide == null) tell("Fertig: ${before.job?.name ?: "Bimbi"}")
        }
        guideSync(before)
    }

    // ---------- resting while nobody is in the kitchen ----------

    /** The screen is dark. It only ever rests when a sensor says nobody is there and nothing is going on. */
    var asleep by mutableStateOf(false)
        private set
    private var lastSeen = System.currentTimeMillis()
    private var lastPresent = lastSeen // a sensor or a hand; unlike lastSeen not kept fresh by a playing radio

    /** Someone is here. True when this only woke the screen: that touch or notch does nothing else. */
    fun stir(): Boolean {
        lastSeen = System.currentTimeMillis()
        lastPresent = lastSeen
        lastTouch = lastSeen
        return asleep.also { asleep = false }
    }

    private fun rest() {
        val busy = (state.phase != Phase.IDLE && state.phase != Phase.OFFLINE) || guide != null || timerEnd != null || alarm != null || doorOpen || pending != null || notice != null ||
            (tool == "hoto" && hoto.weighing.active(now)) ||
            home?.alerts?.isNotEmpty() == true // the fridge stands open: show it, the fridge itself beeps
        if (busy || home?.present != false) lastSeen = now
        if (home?.present != false) lastPresent = now // unknown counts as someone there
        if (radio.station != null && now - maxOf(lastPresent, radio.since) > RADIO_ALONE_MS) {
            Log.i("OpenCook", "radio off: nobody in the kitchen for ${RADIO_ALONE_MS / 60_000} min")
            radio.stop()
        }
        asleep = now - lastSeen > REST_AFTER_MS
        hoto.near = !asleep
    }

    // ---------- the light of the day ----------

    var hourOverride: Float? = null // for looking at the themes: am start … --ef hour 13.5
        set(value) {
            field = value
            daylight()
        }

    // The time of year (Season.kt). For looking at it: am start … --es day 2026-10-31 --es weather snow ("" follows the calendar and the sky again).
    var dayOverride: LocalDate? = null
        set(value) {
            field = value
            daylight()
        }
    var weatherOverride by mutableStateOf<String?>(null)
    var seasons by mutableStateOf(app.prefs.getBoolean("seasons", true))
        private set
    var occasion by mutableStateOf<Occasion?>(null) // null: switched off
        private set

    /** What falls behind the glass right now. */
    val falls get() = occasion?.let { falling(weatherOverride ?: home?.weather?.icon, it.look) }

    fun changeSeasons(on: Boolean) {
        seasons = on
        app.prefs.edit().putBoolean("seasons", on).apply()
        daylight()
    }

    private var plain: Theme? = null // what the hour alone gives, and what it was dressed in: a new theme repaints all glass
    private var dressed: Look? = null

    private fun daylight() {
        val time = Calendar.getInstance()
        val day = dayOverride ?: LocalDate.now()
        val (rise, set) = sun(day.dayOfYear, time.timeZone.getOffset(time.timeInMillis) / 3_600_000f)
        val hour = themeAt(hourOverride ?: (time.get(Calendar.HOUR_OF_DAY) + time.get(Calendar.MINUTE) / 60f), rise, set)
        val now = if (seasons) occasion(day) else null
        if (now?.look !== occasion?.look || now?.greeting != occasion?.greeting) occasion = now
        if (hour === plain && now?.look === dressed) return
        plain = hour
        dressed = now?.look
        C.theme = now?.look?.let { hour.lit(Color(it.lamp), Color(it.corner), Color(it.herbs), it.wall?.map(::Color)) } ?: hour
    }

    private var ticks = 0
    private var refreshing = false
    private val tick: Runnable = object : Runnable {
        override fun run() {
            now = System.currentTimeMillis()
            sync()
            guideTick()
            todayTick()
            scaleTick()
            rest()
            if (ticks % 60 == 0) daylight()
            if (ticks++ % 2 == 0 || tool == "dish" || tool == "fridge") refresh() // a ring at the door should not wait long; an appliance's open page asks every second
            if (doorOpen && now - doorSince > DOOR_SHOWN_MS) closeDoor()
            main.postDelayed(this, 1000)
        }
    }

    /** The clock and the tiles only run while someone can see them. */
    fun visible(on: Boolean) {
        main.removeCallbacks(tick)
        if (on) {
            ticks = 0
            tick.run()
        }
    }

    val serverSet get() = app.hub.configured

    fun refresh() {
        if (!app.hub.configured) {
            home = null
            step = null
            return
        }
        if (refreshing) return
        refreshing = true
        net.execute {
            val tiles = runCatching { app.hub.home() }
            if (System.currentTimeMillis() - todayAt > 10 * 60_000) {
                todayAt = System.currentTimeMillis()
                val plan = runCatching { app.hub.today() }.getOrNull()
                val cards = recipes ?: runCatching { app.hub.recipes() }.getOrNull()
                main.post {
                    plan?.let { today = it }
                    if (recipes == null) recipes = cards
                }
            }
            val current = runCatching { app.hub.step() }
            main.post {
                refreshing = false
                tiles.onSuccess {
                    home = it
                    if (volumeSet?.let { set -> abs(set - (player?.volume ?: -1f)) < 0.02f } == true) volumeSet = null
                    washed(it.dish)
                    cooled(it.fridge)
                    it.lux?.let { lux -> luxLevel = lightFor(lux, luxLevel) }
                    flipped.clear()
                    val door = it.door
                    if (door != null && door.ringing && door.rung != lastRung) {
                        lastRung = door.rung
                        showDoor()
                        app.attention(ToneGenerator.TONE_CDMA_ALERT_NETWORK_LITE, 600, loud = true)
                    }
                }
                tiles.onFailure { home = home?.let { old -> HomeData(old.weather, old.tiles, old.door, shopping = old.shopping) } } // nobody can tell who is there
                current.onSuccess { step = it }
            }
        }
    }

    fun press(id: String, active: Boolean, toggles: Boolean) {
        if (toggles) flipped[id] = !active // answer the finger now, the real state follows
        net.execute {
            runCatching { app.hub.press(id) }.onFailure { app.control.show("Home Assistant", "Das hat nicht geklappt.", 8) }
            main.postDelayed(::refresh, 700)
        }
    }

    fun nextStep() {
        net.execute {
            runCatching { app.hub.next() }
            main.post(::refresh)
        }
    }

    // ---------- the rotary knob ----------

    private val knob = Knob("cook")
    val ring get() = knob.ring
    val focus get() = knob.focus
    val onValue get() = ring && knob.passing && turner(focus) != null // the ring passes a value, a press takes hold of it
    val adjusting get() = ring && !knob.passing && turner(focus) != null // the knob is turning a value
    val spots = HashMap<String, Spot>()

    val layer
        get() = when {
            pinAsk != null -> "pin"
            pending != null -> "confirm"
            alarm != null -> "alarm"
            doorOpen -> "door"
            guide != null -> if (aborting) "guide-abort" else "guide"
            settingsOpen -> "settings"
            tool != null -> tool!!
            cookOpen -> "cook"
            else -> "home"
        }

    private fun param(id: String) = Param.entries.firstOrNull { it.id == id }

    /** What turning the knob does while it stands on [id]; null where turning moves on instead. */
    private fun turner(id: String): ((Int) -> Unit)? = when (id) {
        "timer-dial" -> ::timerStep
        "music-volume" -> { delta -> volumeStep(delta) }
        "radio-volume" -> { delta -> app.radio.volumeStep(delta) }
        "sony-volume" -> { delta -> sonyVolume(delta) }
        "hoto-target" -> { delta -> hoto.weighing.targetStep(delta) }
        "hoto-ratio" -> { delta -> hoto.weighing.ratioStep(delta) }
        "fridge-set", "freezer-set" -> { delta ->
            val part = id.removeSuffix("-set")
            home?.fridge?.let { f ->
                val now = chilled(part, "${if (part == "fridge") f.fridge else f.freezer}")?.toIntOrNull()
                if (now != null) chill(part, "${(now + delta).coerceIn(if (part == "fridge") f.fridgeRange else f.freezerRange)}")
            }
        }
        "recipe-text" -> { delta -> recipeTurn += delta }
        "wake-time" -> { delta -> setWake(at = wakeAt + 5 * delta) }
        else -> id.removePrefix("sony-band:").toIntOrNull()?.takeIf { id.startsWith("sony-band:") }?.let { band -> { delta -> sony.curve(band, (sony.curve.getOrNull(band) ?: 0) + delta) } }
            ?: param(id)?.let { p -> { delta -> step(p, delta) } }
    }

    /** The hi-fi's own page sets the hi-fi, also while the radio plays on the cooker itself. */
    fun sonyVolume(delta: Int) = if (radio.onSpeaker) radio.volumeStep(delta) else sony.volumeStep(delta)

    private var cameFrom = HashMap<String, String>() // the tile or recipe the knob opened: it returns there

    private fun first() = cameFrom[layer]?.takeIf { spots[it]?.layer == layer } ?: FIRST[layer]

    /** What the knob stood on is gone, once the new screen has been drawn. */
    private val settle = Runnable { if (ring && !busy && spots[focus]?.layer != layer) first()?.let(::stand) }

    /** [turn]: +1 one notch right, -1 left, 0 pressed; what that means is up to [Knob]. */
    fun knob(turn: Int) {
        val top = layer
        if (busy && focus in ACTIONS && focus !in spots) return // the button just pressed is still at it
        fun kind(id: String) = if (turner(id) != null) Kind.VALUE else if (id in ACTIONS) Kind.ACTION else if (id.startsWith("close-") || id == "close") Kind.CLOSE else Kind.OTHER
        fun row(y: Float) = (y / 24).roundToInt()
        // Reading order: row by row, left to right, what scrolls as one block. The values and the main buttons come first, the way out last.
        val stops = spots.filterValues { it.layer == top }.entries
            .sortedWith(compareBy({ kind(it.key) }, { row(it.value.pane?.y ?: (spots[it.value.host] ?: it.value).y) }, { row((spots[it.value.host] ?: it.value).y) }, { it.value.x }))
            .map { Stop(it.key, kind(it.key)) }
        when (knob.move(stops, turn, first(), top in WRAP, eager = top == "alarm" || top == "door")) {
            Knob.Does.TURN -> turner(focus)?.invoke(turn)
            Knob.Does.CLICK -> {
                if (top == "home" || focus.startsWith("recipe:")) cameFrom[top] = focus
                spots[focus]?.click?.invoke()
            }
            Knob.Does.NOTHING -> {}
        }
        param(focus)?.let { sel = it }
    }

    /** Where the knob should stand next, e.g. on the first value of a view that just opened. */
    fun stand(id: String) = knob.stand(id)

    /** A finger takes over: the ring goes away. */
    fun touched() {
        knob.ring = false
    }

    private companion object {
        val ACTIONS = setOf("start", "pause", "resume", "stop", "ok", "timer-go", "eggs-go", "recipe-cook", "guide-go")
        val WRAP = setOf("settings", "pin", "dish", "smart", "cook", "timer", "music", "radio", "sony", "fridge", "hoto")
        val FIRST = mapOf(
            "confirm" to "no", "alarm" to "alarm-ok", "door" to "door-close", "settings" to "page-tiles", "pin" to "pin-1",
            "cook" to "time", "timer" to "timer-dial", "scale" to "scale-zero", "hoto" to "hoto-zero", "music" to "music-volume", "home" to "cook",
            "recipes" to "recipe:0", "radio" to "radio-volume", "sony" to "sony-volume", "dish" to "dish-go", "fridge" to "fridge-check", "guide" to "guide-go", "guide-abort" to "guide-keep",
        )
    }
}

/** True when the radio alarm should come on in this minute. */
fun wakeDue(on: Boolean, at: Int, days: Int, time: Calendar): Boolean {
    val day = (time.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Calendar counts from Sunday = 1; here Monday = 0
    return on && time.get(Calendar.HOUR_OF_DAY) * 60 + time.get(Calendar.MINUTE) == at && days and (1 shl day) != 0
}
