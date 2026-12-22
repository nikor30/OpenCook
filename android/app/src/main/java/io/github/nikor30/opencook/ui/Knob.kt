package io.github.nikor30.opencook.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What the knob finds on its way: a value it can turn, a main button, anything else, the way out. */
enum class Kind { VALUE, ACTION, OTHER, CLOSE }

class Stop(val id: String, val kind: Kind)

/**
 * Where the rotary knob stands and what a notch or a press means there.
 *
 * A value it was put on (by opening the sheet, by a press or by a finger) is held: turning changes
 * it and a press moves on to the next one, then to the main button. From a button turning moves
 * the ring over everything, values too; it only passes those, and a press takes hold of one. So
 * every place can be reached in both directions and nothing traps the ring.
 */
class Knob(start: String) {
    var ring by mutableStateOf(false) // in use: show where it stands
    var focus by mutableStateOf(start)
        private set
    var passing by mutableStateOf(false) // on a value without holding it
        private set

    enum class Does { NOTHING, TURN, CLICK }

    fun stand(id: String) {
        focus = id
        passing = false
    }

    /**
     * [turn]: +1 right, -1 left, 0 pressed. [first]: where to stand when the old place is gone.
     * [eager]: a press counts even if nobody has seen yet where the knob stands (an alarm).
     */
    fun move(stops: List<Stop>, turn: Int, first: String?, wrap: Boolean, eager: Boolean = false): Does {
        if (stops.isEmpty()) return Does.NOTHING
        val lost = stops.none { it.id == focus }
        if (lost) stand(stops.firstOrNull { it.id == first }?.id ?: stops[0].id)
        val seen = ring && !lost
        ring = true
        val at = stops.indexOfFirst { it.id == focus }
        val value = stops[at].kind == Kind.VALUE
        if (value && !passing && turn != 0) return Does.TURN
        // The first press or notch only shows where the knob stands, so a stray one starts nothing.
        if (!seen && !eager) return Does.NOTHING
        when {
            value && !passing -> stand(stops[(at + 1) % stops.size].id)
            value && turn == 0 -> passing = false
            turn == 0 -> return Does.CLICK
            else -> {
                focus = stops[if (wrap) Math.floorMod(at + turn, stops.size) else (at + turn).coerceIn(0, stops.lastIndex)].id
                passing = true
            }
        }
        return Does.NOTHING
    }
}
