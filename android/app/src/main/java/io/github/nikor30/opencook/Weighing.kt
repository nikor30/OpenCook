package io.github.nikor30.opencook

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What is done with the kitchen scale's readings: adding up, a target, coffee, counting pieces, and
 * carrying on after the scale has slept. All weights are tenths of a gram.
 *
 * The scale itself only knows "zero" and starts at zero whenever it is switched on. So going on
 * from an earlier weight is done here, by [carry]; the scale's own display cannot be told a number.
 */
class Weighing(
    private val get: (String) -> String?,
    private val put: (String, String) -> Unit,
    private val zeroScale: () -> Unit,
    private val chime: () -> Unit = {},
) {
    enum class Mode { WEIGH, COFFEE, COUNT }

    var mode by mutableStateOf(Mode.WEIGH)
    private var raw by mutableStateOf<Int?>(null) // as the scale says
    private var carry by mutableIntStateOf(0)
    var stable by mutableStateOf(false)
        private set
    /** What lies on the scale; null while it sleeps. */
    val shown: Int? get() = raw?.plus(carry)
    /** The last thing weighed, for when the scale is off. */
    var last by mutableStateOf(get("hoto_last")?.toIntOrNull())
        private set
    private var left by mutableStateOf(get("hoto_left")?.split('@')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 2 })
    private var lostRaw: Int? = null
    private var lostCarry = 0
    private var moved = 0L
    private var movedAt = 0

    // ---------- readings ----------

    fun reading(tenths: Int, settled: Boolean, now: Long) {
        if (raw == null) {
            // Only the radio was gone, the scale was not: then its zero is still where it was.
            lostRaw?.let { if (abs(it) >= 20 && abs(it - tenths) < 20) carry = lostCarry }
            touched(now)
        }
        raw = tenths
        stable = settled
        if (abs(tenths - movedAt) >= 10) {
            movedAt = tenths
            moved = now
        }
        val value = tenths + carry
        if (settled && abs(value) >= 10 && value != last) last = value
        // The thing just added was taken off again, not topped up: the next one starts from an empty plate.
        taken?.let {
            if (settled && abs(tenths + it) <= maxOf(20, abs(it) / 100)) {
                taken = null
                zeroScale()
            }
        }
        if (mode == Mode.WEIGH) reached(value, target * 10)
        if (mode == Mode.COFFEE) brew(value, now)
    }

    /** The scale was set to zero, here or with its own knob. */
    fun zeroed() {
        carry = 0
        drop()
        resetBrew()
    }

    fun lost(now: Long) {
        val value = shown ?: return
        lostRaw = raw
        lostCarry = carry
        left = if (abs(value) >= 10) listOf(value.toLong(), now) else null
        put("hoto_left", left?.joinToString("@") ?: "")
        put("hoto_last", "${last ?: ""}")
        raw = null
        carry = 0
        stable = false
        taken = null
    }

    /** Where the scale fell asleep, as long as it is fresh and nothing new lies on the plate. */
    fun resumable(now: Long): Int? =
        left?.takeIf { now - it[1] < RESUME_MS && carry == 0 && abs(raw ?: 100) < 20 }?.get(0)?.toInt()

    /** The bowl still stands there: count on from where it was. */
    fun resume() {
        carry = left?.get(0)?.toInt() ?: return
        drop()
    }

    fun drop() {
        if (left == null) return
        left = null
        put("hoto_left", "")
    }

    fun touched(now: Long) {
        moved = now
    }

    /** Someone is weighing: the scale should stay awake. */
    fun active(now: Long) = raw != null && now - moved < AWAKE_MS

    fun zero(now: Long) {
        touched(now)
        zeroScale()
    }

    // ---------- adding up ----------

    /** What was added (or, below zero, taken away), in order. */
    var items by mutableStateOf(get("hoto_items").orEmpty().split(',').mapNotNull { it.toIntOrNull() })
        private set
    /** What "clear" threw away, until something new is added. */
    var cleared by mutableStateOf(emptyList<Int>())
        private set
    val sum get() = items.sum()
    private var taken: Int? = null

    /** Adds what lies on the scale ([sign] −1: takes it off the sum) and starts the next one at zero. */
    fun add(sign: Int, now: Long) {
        val value = shown ?: return
        if (abs(value) < 1) return
        keep(items + sign * value)
        cleared = emptyList()
        taken = raw?.takeIf { abs(it) >= 10 }
        zero(now)
    }

    fun remove(index: Int) = keep(items.filterIndexed { i, _ -> i != index })

    /** Clears the list; pressed again it brings it back. */
    fun clear() {
        val before = items
        keep(cleared)
        cleared = before
    }

    private fun keep(list: List<Int>) {
        items = list
        put("hoto_items", list.joinToString(","))
    }

    // ---------- a target ----------

    /** Whole grams; 0: none. */
    var target by mutableIntStateOf(0)
        private set
    private var rung = false

    fun targetStep(delta: Int) {
        val step = if (target + delta.coerceAtMost(0) < 100) 5 else if (target + delta.coerceAtMost(0) < 500) 25 else 50
        target = ((target + delta * step).coerceIn(0, 3000) / step) * step
        rung = false
    }

    /** -1 too little, 0 there (within 1 %, at least 1 g), 1 too much. */
    fun fits(value: Int, goal: Int): Int {
        val band = maxOf(10, goal / 100)
        return if (value < goal - band) -1 else if (value > goal + band) 1 else 0
    }

    private fun reached(value: Int, goal: Int) {
        if (goal <= 0) return
        if (value >= goal && !rung) {
            rung = true
            chime()
        } else if (value < goal * 9 / 10) rung = false
    }

    // ---------- coffee ----------

    /** Ground coffee; 0: not weighed yet. */
    var dose by mutableIntStateOf(0)
        private set
    /** Water for one part of coffee. */
    var ratio by mutableIntStateOf(get("hoto_ratio")?.toIntOrNull() ?: 16)
        private set
    val water get() = dose * ratio
    var brewStart by mutableStateOf<Long?>(null)
        private set
    var brewEnd by mutableStateOf<Long?>(null)
        private set
    /** Grams per second over the last moments. */
    var flow by mutableFloatStateOf(0f)
        private set
    private val trail = ArrayDeque<Pair<Long, Int>>()
    private var most = 0

    fun takeDose(now: Long) {
        val value = shown?.takeIf { it >= 10 } ?: return
        dose = value
        zero(now)
    }

    fun ratioStep(delta: Int) {
        ratio = (ratio + delta).coerceIn(2, 20)
        put("hoto_ratio", "$ratio")
    }

    fun newCoffee() {
        dose = 0
        resetBrew()
    }

    private fun resetBrew() {
        brewStart = null
        brewEnd = null
        flow = 0f
        most = 0
        rung = false
        trail.clear()
    }

    // The clock starts with the first water and stops when the pot is lifted off.
    private fun brew(value: Int, now: Long) {
        if (dose == 0 || brewEnd != null) return
        if (brewStart == null) {
            if (value !in 20..300) return // more at once is a pot being put down, not water
            brewStart = now
        }
        most = maxOf(most, value)
        if (value < most - 200) {
            brewEnd = now
            flow = 0f
            return
        }
        trail.addLast(now to value)
        while (trail.size > 2 && now - trail.first().first > 2000) trail.removeFirst()
        val (since, from) = trail.first()
        if (now - since >= 500) flow = ((value - from) / 10f / ((now - since) / 1000f)).coerceAtLeast(0f)
        if (now - brewStart!! > 10_000) reached(value, water)
    }

    // ---------- pieces ----------

    /** One piece, in tenths of a gram. */
    var piece by mutableStateOf<Float?>(null)
        private set
    val pieces get() = piece?.let { one -> shown?.let { (it / one).roundToInt() } }

    /** [count] of them lie on the scale right now; null forgets them. */
    fun learn(count: Int?) {
        piece = count?.let { n -> shown?.takeIf { it >= 10 }?.let { it / n.toFloat() } }
    }

    companion object {
        const val RESUME_MS = 60 * 60_000L
        const val AWAKE_MS = 10 * 60_000L // then it may switch itself off; three small batteries run it

        /** A weight in the unit the scale's knob is set to (its codes: 0 g, 1 ml, 2 oz, 3 lb:oz). */
        fun text(tenths: Int, unit: Int): Pair<String, String> = when (unit) {
            2 -> "%.2f".format(Locale.GERMANY, tenths / 283.495f) to "oz"
            3 -> {
                val ounces = (abs(tenths) / 28.3495f).roundToInt() // tenths of an ounce
                "%s%d:%04.1f".format(Locale.GERMANY, if (tenths < 0) "−" else "", ounces / 160, ounces % 160 / 10f) to "lb:oz"
            }
            else -> "%,.1f".format(Locale.GERMANY, tenths / 10f).replace('-', '−') to if (unit == 1) "ml" else "g"
        }
    }
}
