package io.github.nikor30.opencook

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.util.Calendar
import java.util.Timer
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.schedule
import kotlin.concurrent.thread

/**
 * The hi-fi next to the cooker (Sony CMT-X5CDB), remote-controlled over Bluetooth: its sources,
 * volume, stations, disc and sound (docs/protocol/sony-tandem.md).
 *
 * The hi-fi dials in. When its Bluetooth connection to the cooker comes up it looks for this
 * service on the cooker and opens a serial channel to it; nothing here can call the hi-fi.
 *
 * [post] runs what changes the state where the screen reads it; [wire] replaces Bluetooth in tests.
 */
class Sony(private val post: (() -> Unit) -> Unit = { it() }, private val wire: ((ByteArray) -> Unit)? = null) {
    /** The hi-fi has said what it can do and takes commands. */
    var linked by mutableStateOf(false)
        private set
    /** Its own sources in its own order, see [NAMES]. */
    var sources by mutableStateOf(emptyList<Int>())
        private set
    /** What it plays. Null: it has not said, which after dialling in means the cooker's Bluetooth sound. */
    var source by mutableStateOf<Int?>(null)
        private set
    /** 0–[volumeMax]; null until it has said. */
    var volume by mutableStateOf<Int?>(null)
        private set
    var volumeMax by mutableStateOf(31)
        private set
    /** The station or the track. */
    var title by mutableStateOf<String?>(null)
        private set
    /** The DAB ensemble or the frequency; artist and album of a track. */
    var subtitle by mutableStateOf<String?>(null)
        private set
    /** What the station writes along, e.g. the song. */
    var text by mutableStateOf<String?>(null)
        private set
    /** The station's place among the presets, from 1; 0: not a stored one. */
    var preset by mutableStateOf(0)
        private set
    /** The stored stations of the tuner it plays, one per place; null: nothing stored there. Empty until read. */
    var presets by mutableStateOf(emptyList<String?>())
        private set
    /** Disc or stick: true plays, false rests, null: nothing in it or not said. */
    var playing by mutableStateOf<Boolean?>(null)
        private set
    /** Place in [EQ]; null until it has said. */
    var eq by mutableStateOf<Int?>(null)
        private set
    /** "ClearAudio+": the hi-fi picks the sound itself and the equalizer rests. */
    var clearAudio by mutableStateOf<Boolean?>(null)
        private set
    var wide by mutableStateOf<Boolean?>(null)
        private set
    /** The equalizer's own curve ("Eigener"): one level per band of [BANDS], -[CURVE_MAX]…[CURVE_MAX]. Empty until read. */
    var curve by mutableStateOf(emptyList<Int>())
        private set
    /** Stations are being stored or swapped: the tuner hops between them and takes nothing else meanwhile. */
    var arranging by mutableStateOf(false)
        private set
    /** Minutes until it switches itself off; 0: stays on. */
    var sleep by mutableStateOf<Int?>(null)
        private set

    /** It plays what the cooker sends over Bluetooth (or has not said otherwise). */
    val onBluetooth get() = source == null || source == PHONE || source == 0x0B
    val tuner get() = source == DAB || source == FM
    val disc get() = source == CD || source == USB

    // ---------- what it says ----------

    /** One message from the hi-fi, without its frame. */
    fun take(p: ByteArray) {
        if (p.isEmpty()) return
        val b = IntArray(p.size) { p[it].toInt() and 0xFF }
        fun at(i: Int) = b.getOrElse(i) { 0 }
        when (b[0]) {
            0x00 -> { // it starts over: sources follow from byte 5, one byte each below version 0x5000
                forget()
                sources = b.drop(5).take(at(4))
                val now = Calendar.getInstance()
                fun bcd(v: Int) = v / 10 * 16 + v % 10
                write(0x10, 2, 1) // the app is in front, on its first page
                write(0x01, bcd(now.get(Calendar.HOUR_OF_DAY)), bcd(now.get(Calendar.MINUTE)), bcd(now.get(Calendar.SECOND)))
                write(0x05, 0, 0, 3) // reads nothing aloud; German
            }
            0x03 -> { // it has listed all it can do
                linked = true
                write(0x91, 0x01)
                write(0x91, 0x10, 0x1F, 0xFF, 0)
                write(0x91, 0x10, 0x2F, 0xFF, 0)
                write(0x91, 0x11, 0xFF, 0xFF, 0)
                write(0x91, 0x20, 1, 0xFF, 0xFF, 0)
                write(0xF2, 0x13, 0x0F, 0xFF)
            }
            0x06 -> if (at(1) == 0x01) volumeMax = (at(3) - 1).coerceAtLeast(1)
            0x31 -> playsNow(at(1))
            0x32 -> { // it asks for a source: agree
                write(0x30, sources.indexOf(at(1)).let { if (it < 0) 0xFF else it }, 1, at(1), 0)
                playsNow(at(1))
            }
            0x40 -> { // DAB (band 0x20) names its ensemble in 0x44; FM has only the frequency
                heard(if (at(2) == 0x20) DAB else FM)
                preset = at(8)
                if (at(2) != 0x20) subtitle = frequency(at(4) * 256 + at(5), at(6), at(7))
                if (at(1) == 0 && steps.firstOrNull()?.let { !it.store && it.index + 1 == at(8) } == true) stepDone()
                // On air: only now it hands out its list (asked while it still tunes in, it closes the list at once).
                if (at(1) == 0 && linked && presets.isEmpty() && browse == null) readPresets()
            }
            0x41 -> title = if (at(1) == 2) said(p, 3, at(2)) else null
            0x44 -> {
                if (at(1) >= 0x10) heard(DAB)
                val words = if (at(2) == 2) said(p, 4, at(3))?.takeUnless { it == "No Label" || it == "No Information" } else null
                when (at(1)) {
                    0x00, 0x11, 0x12 -> title = words ?: title
                    0x10 -> if (words != null) subtitle = words
                    0x13 -> text = words
                }
            }
            0x92, 0x94 -> when (at(1)) {
                0x01 -> { volume = at(2); stepSent = 0; nudge() }
                else -> if (b[0] == 0x94) when (at(1).takeIf { linked }) { // a setting changed, at the hi-fi or from here: read it
                    0x10 -> { write(0x91, 0x10, 0x1F, 0xFF, 0); write(0x91, 0x10, 0x2F, 0xFF, 0) }
                    0x11 -> write(0x91, 0x11, 0xFF, 0xFF, 0)
                    0x20 -> write(0x91, 0x20, 1, 0xFF, 0xFF, 0)
                } else when (at(1)) {
                    0x10 -> when {
                        at(7) == 0 && at(2) in 0x10..0x16 -> eq = at(2) - 0x10 // a choice from a list comes back as its id
                        // Pairs of band and level. It takes levels 1–21, but reports those below the middle 42 higher (10 comes back as 52).
                        at(7) == 0x10 -> curve = (0 until at(8) / 2).map { (Math.floorMod(at(10 + 2 * it) - CURVE_MID + 21, 42) - 21).coerceIn(-CURVE_MAX, CURVE_MAX) }
                    }
                    0x11 -> clearAudio = at(9) == 1
                    0x20 -> wide = at(3) == 0x1F
                }
            }
            0xF3 -> if (at(1) == 0x13) sleep = (9 - at(2)).coerceIn(0, 9) * 10
            0xF5 -> if (at(1) == 0x13) write(0xF2, 0x13, 0x0F, 0xFF)
            0xA0, 0x50 -> {
                heard(if (b[0] == 0xA0) CD else USB)
                playing = when (at(1)) { 0x00 -> true; 0xA0, 0xA1, 0xA2, 0xA3 -> null; else -> false }
            }
            0xA1, 0x51 -> {
                val words = if (at(2) == 2) said(p, 4, at(3)) else null
                when (at(1)) {
                    0 -> title = words
                    1 -> album = words
                    2 -> artist = words
                }
                if (at(1) != 0) subtitle = listOfNotNull(artist, album).joinToString(" · ").ifEmpty { null }
            }
            0xA4, 0x54 -> clearPlaying()
            0xE0 -> if (at(2) == 2) browse?.let { ask -> // the list is ready
                if (ask.play != null) {
                    write(0xE2, ask.source, 0x10, ask.play shr 8, ask.play and 0xFF)
                    leave(ask.source)
                } else {
                    if (ask.store != null) write(0xE2, ask.source, 0x11, ask.store shr 8, ask.store and 0xFF)
                    write(0xE3) // and read the list (again)
                }
            }
            0xE4 -> browse?.let { ask ->
                ask.count = at(1) * 256 + at(2)
                if (ask.count == 0) leave(ask.source) else write(0xE5, 0, 0, 0, PAGE)
            }
            0xE6 -> browse?.let { ask ->
                ask.names += said(p, 8, at(7))?.takeUnless { it == "No Preset" || it == FM_EMPTY }
                when {
                    ask.names.size >= ask.count -> {
                        // Nothing can be deleted, so the copy a swap leaves behind counts as an empty place.
                        names = ask.names.toList()
                        presets = names.mapIndexed { i, name -> name.takeIf { names.indexOf(it) == i } }
                        leave(ask.source)
                        if (ask.store != null) stepDone()
                    }
                    ask.names.size % PAGE == 0 -> write(0xE5, ask.names.size shr 8, ask.names.size and 0xFF, 0, PAGE)
                }
            }
            0xE1 -> if (at(1) != 2 && at(1) != 3) { // it closed the list or refused
                browse = null
                giveUp()
            }
        }
    }

    private var names = emptyList<String?>() // the places as the hi-fi lists them, copies included

    /** [preset], or the first place of that station when the hi-fi plays it from a copy further down. */
    val place get() = names.getOrNull(preset - 1)?.let { names.indexOf(it) + 1 } ?: preset

    private var album: String? = null
    private var artist: String? = null

    /** After dialling in it does not say what it plays; what it reports about a source tells. */
    private fun heard(id: Int) {
        if (source == null) source = id
    }

    private fun playsNow(id: Int) {
        if (id != source) {
            clearPlaying()
            presets = emptyList()
            names = emptyList()
            browse = null
            giveUp(read = false)
        }
        source = id
    }

    private fun clearPlaying() {
        title = null
        subtitle = null
        text = null
        album = null
        artist = null
        preset = 0
        playing = null
    }

    private fun forget() {
        linked = false
        source = null
        volume = null
        eq = null
        clearAudio = null
        wide = null
        sleep = null
        presets = emptyList()
        names = emptyList()
        curve = emptyList()
        browse = null
        goal = null
        giveUp()
        clearPlaying()
    }

    /** The text of [length] bytes from [from]; the hi-fi pads with spaces and zeros and knows no umlauts. */
    private fun said(p: ByteArray, from: Int, length: Int): String? =
        if (from + length > p.size) null else String(p, from, length, Charsets.ISO_8859_1).trim { it <= ' ' }.ifEmpty { null }

    private fun frequency(value: Int, unit: Int, digits: Int): String? {
        if (value == 0) return null
        var number = value.toString()
        if (digits in 1 until number.length) number = number.dropLast(digits) + "," + number.takeLast(digits)
        return "$number ${if (unit == 1) "kHz" else "MHz"}"
    }

    // ---------- what it is told ----------

    /**
     * Its own source [id], e.g. [DAB].
     *
     * Coming from the cooker's Bluetooth sound the hi-fi first comes down to [QUIET]: the cooker may
     * have been doing the quieting for a hi-fi left at full volume, and its own sources would then
     * come on at that full volume (it did, at 31 of 31, on 2026-12-19).
     */
    fun source(id: Int) {
        val index = sources.indexOf(id)
        if (index < 0) return
        if (onBluetooth && (volume ?: volumeMax) > QUIET) volumeTo(QUIET) { write(0x30, index, 1, id, 0) } else write(0x30, index, 1, id, 0)
    }

    /** Back to what the cooker plays over Bluetooth. */
    fun bluetooth() = write(0x30, sources.size, 1, PHONE, 0)

    /** Standby. Nothing here can switch it on again: asleep it hangs up. */
    fun off() = write(0x30, 0, 0, OFF, 0)

    private var goal: Int? = null
    private var reached: (() -> Unit)? = null
    private var goalUntil = 0L
    private var stepSent = 0L // when a step went out that the hi-fi has not answered yet; 0: none

    /** The hi-fi only takes single steps, so it is walked to [level]; [then] runs once it is there. */
    fun volumeTo(level: Int, then: () -> Unit = {}) {
        goal = level.coerceIn(0, volumeMax)
        reached = then
        goalUntil = System.currentTimeMillis() + STEP_MS
        if (System.currentTimeMillis() - stepSent > ACK_MS) nudge() // else its answer to the step under way walks on
    }

    fun volumeStep(delta: Int) {
        volumeTo((goal ?: volume ?: return) + delta)
    }

    private fun nudge() {
        val want = goal ?: return
        val now = volume ?: return write(0x91, 0x01)
        // A walk that stalled is over: the next turn of the hi-fi's own knob must not resume it.
        if (now == want || System.currentTimeMillis() > goalUntil) {
            goal = null
            reached.also { reached = null }?.takeIf { now == want }?.invoke()
            return
        }
        goalUntil = System.currentTimeMillis() + STEP_MS
        stepSent = System.currentTimeMillis()
        write(0x93, 0x01, if (want > now) 1 else 0, 1) // one step per message, whatever count it carries
    }

    /** [SEEK_UP], [NEXT], [PLAY] …: the key of that name for the source it plays. */
    fun key(key: Key) {
        when {
            tuner -> key.tuner?.let { write(0x42, it) }
            source == CD -> key.disc?.let { write(0xA2, it) }
            source == USB -> key.disc?.let { write(0x52, it) }
        }
    }

    private class Browse(val source: Int, val play: Int?, val store: Int?) {
        var count = 0
        val names = ArrayList<String?>()
    }

    private var browse: Browse? = null

    // FM's list is asked for as the plain tuner (1), as Sony's own app does; DAB under its own number.
    private fun enter(play: Int? = null, store: Int? = null) {
        if (!tuner) return
        val list = if (source == DAB) DAB else 0x01
        browse = Browse(list, play, store)
        write(0xE2, list, 1, 0, 1)
    }

    private fun leave(list: Int) {
        browse = null
        write(0xE2, list, 0, 0, 0)
    }

    /** Reads the stored stations of the tuner it plays into [presets]. */
    fun readPresets() {
        if (!arranging) enter()
    }

    /** Plays the stored station at [place], from 1. */
    fun preset(place: Int) {
        if (!arranging) enter(play = place - 1)
    }

    // ---------- storing and sorting stations ----------

    /** One hop: play the station at [index] and wait until it is on air, or store what plays there. */
    private class Step(val store: Boolean, val index: Int)

    private val steps = ArrayDeque<Step>()
    private var hop = 0 // counts the hops, so a late watchdog knows its hop is long over
    private val clock by lazy { Timer("sony-steps", true) }

    /** Stores the station that plays at [place], from 1; what was there is gone. */
    fun store(place: Int): Boolean {
        if (arranging || !tuner || place - 1 !in presets.indices) return false
        return arrange(listOf(Step(true, place - 1)))
    }

    /**
     * The stations at the places [a] and [b] change places.
     *
     * The hi-fi can only store what it plays, so this plays one, parks it on a free place, and
     * stores each at the other's place: three hops that can be heard. The parked copy stays (the
     * hi-fi cannot delete) and counts as free again, see [presets]. False: no free place to park on.
     */
    fun swap(a: Int, b: Int): Boolean {
        val (i, j) = a - 1 to b - 1
        if (arranging || !tuner || i == j || presets.getOrNull(i) == null || presets.getOrNull(j) == null) return false
        val park = presets.indexOfLast { it == null }.takeIf { it >= 0 } ?: return false
        val back = when (preset) { a -> b; b -> a; else -> preset } // what played before plays again
        return arrange(
            listOf(Step(false, i), Step(true, park), Step(false, j), Step(true, i), Step(false, park), Step(true, j)) +
                if (back > 0) listOf(Step(false, back - 1)) else emptyList(),
        )
    }

    private fun arrange(todo: List<Step>): Boolean {
        steps.addAll(todo)
        arranging = true
        step()
        return true
    }

    private fun step() {
        val next = steps.firstOrNull() ?: run {
            arranging = false
            return
        }
        if (!next.store && preset == next.index + 1) return stepDone() // it plays that one already and would not say so again
        if (next.store) enter(store = next.index) else enter(play = next.index)
        val mine = ++hop
        // shortcut: no test replaces this clock; a hop the hi-fi never finishes ends the arranging after HOP_MS.
        if (wire == null) clock.schedule(HOP_MS) { post { if (mine == hop && arranging) giveUp() } }
    }

    private fun stepDone() {
        steps.removeFirstOrNull() ?: return
        step()
    }

    private fun giveUp(read: Boolean = true) {
        if (!arranging) return
        steps.clear()
        hop++
        arranging = false
        if (read && linked && tuner) enter() // show what is stored now
    }

    // ---------- sound ----------

    fun eq(place: Int) {
        if (place in EQ.indices) write(0x93, 0x10, 0x10 + place, 0xFF, 0, 0)
    }

    /** Sets [band] (from 0, see [BANDS]) of the equalizer's own curve to [level]. */
    fun curve(band: Int, level: Int) = curve(curve.toMutableList().also { if (band in it.indices) it[band] = level })

    /** The whole own curve, one level per band. */
    fun curve(levels: List<Int>) {
        if (levels.size != curve.size || levels.isEmpty()) return
        curve = levels.map { it.coerceIn(-CURVE_MAX, CURVE_MAX) } // shown at once: the knob counts on from here
        write(0x93, 0x10, 0x20, 0xFF, 0x10, 2 * curve.size, *curve.flatMapIndexed { band, level -> listOf(band + 1, level + CURVE_MID) }.toIntArray())
    }

    fun clearAudio(on: Boolean) = write(0x93, 0x11, 0xFF, 0xFF, 1, 1, if (on) 1 else 0)

    fun wide(on: Boolean) = write(0x93, 0x20, 1, if (on) 0x1F else 0x0F, 0xFF, 0, 0)

    /** [minutes] in tens up to 90; 0: stay on. */
    fun sleep(minutes: Int) = write(0xF4, 0x13, 9 - (minutes / 10).coerceIn(0, 9), 0xFF, 0, 0)

    /** What the network may know, see [Api]. */
    fun json(): JSONObject = JSONObject()
        .put("linked", linked)
        .put("source", if (!linked) JSONObject.NULL else if (onBluetooth) "bluetooth" else NAMES[source] ?: "off")
        .put("sources", JSONArray(sources.mapNotNull { NAMES[it] } + "bluetooth"))
        .put("volume", volume ?: JSONObject.NULL)
        .put("volume_max", volumeMax)
        .put("title", title ?: JSONObject.NULL)
        .put("subtitle", subtitle ?: JSONObject.NULL)
        .put("text", text ?: JSONObject.NULL)
        .put("preset", place)
        .put("presets", JSONArray(presets.map { it ?: JSONObject.NULL }))
        .put("arranging", arranging)
        .put("playing", playing ?: JSONObject.NULL)
        .put("eq", eq?.let { EQ[it] } ?: JSONObject.NULL)
        .put("eqs", JSONArray(EQ))
        .put("curve", JSONArray(curve))
        .put("clear_audio", clearAudio ?: JSONObject.NULL)
        .put("wide", wide ?: JSONObject.NULL)
        .put("sleep", sleep ?: JSONObject.NULL)

    // ---------- the line ----------

    private val queue = Executors.newSingleThreadExecutor { Thread(it, "sony-out").apply { isDaemon = true } }
    private val acked = Semaphore(0)
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var out: OutputStream? = null
    @Volatile private var seq = 0

    private fun write(vararg bytes: Int) {
        val payload = ByteArray(bytes.size) { bytes[it].toByte() }
        if (wire != null) return wire.invoke(payload)
        Log.v("Sony", "> " + payload.joinToString(" ") { "%02x".format(it) })
        // One message at a time: each is repeated until the hi-fi acknowledges it with the other sequence number.
        queue.execute {
            val stream = out ?: return@execute
            acked.drainPermits()
            try {
                repeat(RESENDS) {
                    synchronized(stream) { stream.write(Tandem.frame(Tandem.DATA, seq, payload)) }
                    if (acked.tryAcquire(ACK_MS, TimeUnit.MILLISECONDS)) return@execute
                }
                socket?.close() // it stopped answering: hang up, it dials in again with its next Bluetooth connection
            } catch (e: IOException) {
                Log.i("Sony", "write: $e")
            }
        }
    }

    /** Waits for the hi-fi for as long as the app lives. */
    fun listen() = thread(name = "sony", isDaemon = true) {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return@thread
        while (true) {
            try {
                if (adapter.isEnabled) adapter.listenUsingRfcommWithServiceRecord(SERVICE, ID).use { server ->
                    while (true) server.accept().use(::serve)
                }
            } catch (e: IOException) {
                Log.i("Sony", "listen: $e") // Bluetooth went off: listen again once it is back
            }
            Thread.sleep(2000)
        }
    }

    private fun serve(line: BluetoothSocket) {
        val stream = line.outputStream
        var last = -1
        seq = 0
        socket = line
        out = stream
        val reader = Tandem.Reader { type, number, payload ->
            if (type == Tandem.ACK) {
                if (number != seq) {
                    seq = number
                    acked.release()
                }
            } else if (type < 0x10) { // every kind of data wants its ACK, with the other number
                synchronized(stream) { stream.write(Tandem.frame(Tandem.ACK, 1 - number)) }
                // What it repeats because an ACK got lost carries the same number again; its "connect" starts the count over.
                if (type == Tandem.DATA && payload.isNotEmpty() && (number != last || payload[0].toInt() == 0)) {
                    last = number
                    Log.v("Sony", "< " + payload.joinToString(" ") { "%02x".format(it) }) // adb logcat -s Sony: the whole talk
                    post { take(payload) }
                }
            }
        }
        try {
            val buffer = ByteArray(1024)
            while (true) {
                val n = line.inputStream.read(buffer)
                if (n < 0) break
                reader.feed(buffer, n)
            }
        } catch (e: IOException) {
            Log.i("Sony", "line: $e")
        } finally {
            out = null
            post(::forget)
        }
    }

    /** What a key means per source; null: that source has no such key. */
    enum class Key(val tuner: Int?, val disc: Int?) {
        NEXT(0x05, 0x02), PREVIOUS(0x06, 0x03), SEEK_UP(0x01, null), SEEK_DOWN(0x02, null),
        PLAY(null, 0x07), PAUSE(null, 0x01), STOP(null, 0x06),
    }

    companion object {
        const val PHONE = 0x00
        const val USB = 0x02
        const val CD = 0x04
        const val AUX = 0x05
        const val DAB = 0x07
        const val OFF = 0x0F
        const val FM = 0x10
        val NAMES = mapOf(CD to "cd", USB to "usb", DAB to "dab", FM to "fm", AUX to "aux")

        /** The equalizer's presets as the CMT-X5CDB lists them (ids 0x10FF–0x16FF). */
        val EQ = listOf("R&B / Hip-Hop", "Rock", "Pop", "Klassik", "Jazz", "Flat", "Eigener")

        /** The centre frequencies of the own curve's bands in Hz, as the hi-fi lists them. */
        val BANDS = listOf(100, 330, 1000, 3300, 10000)
        const val CURVE_MAX = 10
        private const val CURVE_MID = 11 // the hi-fi counts its 21 levels from 1
        private const val HOP_MS = 20_000L // a DAB station is on air within a few seconds

        /** Loud enough to hear that a source came on, quiet enough for a kitchen. */
        const val QUIET = 10
        /** shortcut: an empty FM place reads as the band's lowest frequency; a station saved on exactly 87.5 MHz is hidden too. */
        const val FM_EMPTY = "87.50MHz"
        private const val PAGE = 20 // stations it hands over per request
        private const val RESENDS = 10
        private const val ACK_MS = 750L
        private const val STEP_MS = 3000L
        private const val SERVICE = "com.sony.songpal.tandem" // the record the hi-fi looks for
        private val ID = UUID.fromString("91819D50-5D72-4478-A001-29EB2C763568")
    }
}
