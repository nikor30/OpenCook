package io.github.nikor30.opencook.driver

import java.io.IOException

/*
 * Frames, status and cook profiles of the cooker's MCU on /dev/ttyS2
 * (docs/protocol/c3os-serial-ttyS2.md). This is the second implementation next to
 * core/opencook/drivers/c3os_serial/protocol.py; both are held to the same test vectors
 * (tools/android_vectors.py). The limits here are the safety clamps: nothing a caller sends
 * can lift them.
 */

/** A value breaks a device limit, or the cooker refuses a command. The message is shown to the user. */
class ControlError(message: String) : Exception(message)

object Method {
    const val STATUS_SET = 0x20
    const val STATUS_DATA = 0x21
    const val START = 0x80
    const val PAUSE = 0x81
    const val STOP = 0x82
    const val TARE = 0x83
    const val PROCEED = 0x85
    const val RUN_DURATION = 0x86
    const val RUN_TEMP = 0x87
    const val RUN_SPEED = 0x88
    const val FAIL = 0x01
}

const val MIN_TEMP_C = 35
const val MAX_TEMP_C = 150
const val HOT_TEMP_C = 80
const val MAX_SPEED_WHEN_HOT = 6 // in our levels; the cooker shows 3,0
const val SPEED_LEVELS = 20 // half steps of the cooker's 0,5–10
const val MAX_DURATION_S = 24 * 3600
const val LONG_RUN_S = 4 * 3600 // heated runs beyond this need the calibrated scale as a watch, see Cooker
const val KEEP_WARM_MIN_C = 60
const val KEEP_WARM_MAX_C = 80
const val MAX_NAME = 80

private const val RAW_SPEED_PER_LEVEL = 5 // speed byte = cooker level × 10
private const val PHASES = 15
private const val PHASE_BASE = 28
private const val PHASE_STRIDE = 12

private const val PULSE_CYCLE_S = 6
private const val CLEAN_TYPE = 3 // the stock cleaning programmes: pulses that change direction
private const val CLEAN_ON_S = 4

/**
 * Kneading: pulses in reverse, so the blunt side of the blades pushes the dough instead of cutting it
 * (the stock programme, speed type 5, runs mostly forward). [onS]: seconds the motor turns in every 6.
 * [seconds]: how long it usually takes. [heat]: K per minute the motor turns, [endC]: what the dough
 * should have afterwards; both only set the water temperature. shortcut: heat is an estimate until it
 * is measured in the pot.
 */
enum class Dough(val label: String, val level: Int, val onS: Int, val seconds: Int, val heat: Double, val endC: Int) {
    WHEAT("Weizen", 9, 3, 180, 3.0, 25),
    FIRM("Fester Teig", 8, 3, 240, 2.5, 24), // pizza, rolls: more torque, so slower
    RICH("Butterteig", 9, 4, 240, 3.0, 25), // fat holds the gluten back
    SPELT("Dinkel", 8, 2, 180, 2.0, 24), // weak gluten, quickly overworked
    RYE("Roggen", 6, 3, 180, 1.0, 28), // builds no gluten: only mixed
    ;

    /** Seconds the motor really turns in a run of [durationS]. */
    fun net(durationS: Int) = durationS * onS / PULSE_CYCLE_S
}

// Factory default profile (format data): 28 header bytes, 15 phases × 12, CRC16.
private const val DEFAULT_PROFILE =
    "070a0000000000810000630000000000000000000000000000000000000000" +
        "dc0078141400000a0a000000b40078141400000a0a000000b40078141400000a0a000000" +
        "b40078141400000a0a000000b40078141400000a0a000000b40078141400000a0a000000" +
        "b40078141400000a0a000000b40078141400000a0a000000b40078141400000a0a000000" +
        "b40078141400000a0a000000b40078141400000a0a000000b40078141400000a0a000000" +
        "b40078141400000a0a000000b40078141400000a0a000000b40078141400000a0a4e22"

private fun u(b: Byte) = b.toInt() and 0xFF

fun hex(text: String) = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

/** CRC-16/CCITT (XMODEM): polynomial 0x1021, start 0. */
fun crc16(data: ByteArray, length: Int = data.size): Int {
    var crc = 0
    for (i in 0 until length) {
        crc = crc xor (u(data[i]) shl 8)
        repeat(8) { crc = (if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1) and 0xFFFF }
    }
    return crc
}

/** 0x5A | index | method | length (u16 LE) | data | CRC16. To the MCU the CRC goes big-endian. */
fun encodeFrame(method: Int, data: ByteArray, index: Int): ByteArray {
    val out = ByteArray(7 + data.size)
    out[0] = 0x5A
    out[1] = index.toByte()
    out[2] = method.toByte()
    out[3] = data.size.toByte()
    out[4] = (data.size shr 8).toByte()
    data.copyInto(out, 5)
    val crc = crc16(out, out.size - 2)
    out[out.size - 2] = (crc shr 8).toByte()
    out[out.size - 1] = crc.toByte()
    return out
}

class Frame(val index: Int, val method: Int, val data: ByteArray)

/** Checks a frame from the MCU; its CRC arrives little-endian (seen on the real device). */
fun decodeFrame(buf: ByteArray): Frame {
    if (buf.size < 7 || buf[0] != 0x5A.toByte()) throw IOException("kein gültiger Frame-Anfang")
    val end = 5 + (u(buf[3]) or (u(buf[4]) shl 8))
    if (buf.size < end + 2) throw IOException("Frame zu kurz")
    if ((u(buf[end]) or (u(buf[end + 1]) shl 8)) != crc16(buf, end)) throw IOException("CRC stimmt nicht")
    return Frame(u(buf[1]), u(buf[2]), buf.copyOfRange(5, end))
}

object Code { // status byte of the MCU
    const val STANDBY = 0
    const val COOKING = 1
    const val KEEP_WARM = 2
    const val PAUSED = 3
    const val ERROR = 8
    const val LOCKING = 9
    const val TURBO = 10
    const val FINISHED = 11
}

data class Status(
    val status: Int,
    val phase: Int,
    val heaterGear: Int,
    val tempC: Int, // rounded to 5 like the stock app shows it
    val motorDir: Int, // 0 off, 1 forward, 2 reverse
    val motorRpm: Int,
    val weightG: Int,
    val errorCode: Int,
    val elapsedS: Int,
)

fun parseStatus(d: ByteArray): Status {
    if (d.size != 24) throw IOException("STATUS_DATA ist 24 Bytes, bekam ${d.size}")
    val raw = u(d[4])
    val rest = raw % 5
    return Status(
        status = u(d[0]),
        phase = u(d[1]),
        heaterGear = u(d[3]),
        tempC = if (rest >= 4) raw + 5 - rest else raw - rest,
        motorDir = u(d[6]),
        motorRpm = u(d[12]) or (u(d[13]) shl 8),
        weightG = (u(d[14]) or (u(d[15]) shl 8)).toShort().toInt(),
        errorCode = u(d[11]),
        elapsedS = u(d[16]) or (u(d[17]) shl 8) or (u(d[18]) shl 16) or (u(d[19]) shl 24),
    )
}

/** One run, in OpenCook units: seconds, °C, speed level 0–20. Same fields as the core's `Job`. */
data class Job(
    val mode: String = "manual", // manual | keep_warm | knead | clean | whisk | gentle (manual with an insert on the blades)
    val durationS: Int,
    val tempC: Int? = null,
    val speedLevel: Int? = null,
    val reverse: Boolean = false,
    val name: String? = null,
    val dough: Dough = Dough.WHEAT, // knead only
)

/** Changes to the running job; null stays as it is. */
data class Change(
    val durationS: Int? = null,
    val tempC: Int? = null,
    val speedLevel: Int? = null,
    val reverse: Boolean? = null,
) {
    fun validate() {
        if (durationS != null && durationS !in 1..MAX_DURATION_S) throw ControlError("Dauer 1 s bis 24 h.")
        if (tempC != null && tempC !in 0..MAX_TEMP_C) throw ControlError("Temperatur 0–$MAX_TEMP_C °C.")
        if (speedLevel != null && speedLevel !in 0..SPEED_LEVELS) throw ControlError("Stufe 0–10.")
    }
}

private fun level(l: Int) = (l / 2.0).toString().removeSuffix(".0").replace('.', ',')

/**
 * Inserts on the blades and the highest level they stand: Xiaomi says the whisk breaks above 5,0;
 * under the blade cover the food is only meant to be moved, not cut.
 */
val INSERT_MAX_SPEED = mapOf("whisk" to 10, "gentle" to 2)
private val INSERT_NAMES = mapOf("whisk" to "dem Schneebesen", "gentle" to "dem Klingenschutz")

fun checkInsert(mode: String, speedLevel: Int?) {
    val max = INSERT_MAX_SPEED[mode] ?: return
    if ((speedLevel ?: 0) > max) throw ControlError("Mit ${INSERT_NAMES[mode]} höchstens Stufe ${level(max)}.")
}

fun checkClamps(tempC: Int?, speedLevel: Int?) {
    if (tempC != null && tempC !in MIN_TEMP_C..MAX_TEMP_C) {
        throw ControlError("$tempC °C außerhalb $MIN_TEMP_C–$MAX_TEMP_C °C (manuell)")
    }
    if (speedLevel != null && speedLevel !in 0..SPEED_LEVELS) {
        throw ControlError("Stufe ${level(speedLevel)} außerhalb 0–10")
    }
    if (tempC != null && tempC > HOT_TEMP_C && speedLevel != null && speedLevel > MAX_SPEED_WHEN_HOT) {
        throw ControlError(
            "Stufe ${level(speedLevel)} über $HOT_TEMP_C °C nicht erlaubt (max. ${level(MAX_SPEED_WHEN_HOT)})",
        )
    }
}

// The stock app's coding: minutes:seconds, or hours:minutes with bit 7 set from 128 min on.
private fun duration(seconds: Int): ByteArray {
    val minutes = seconds / 60
    // Beyond 127 min the first byte carries hours (bit 7 set); `minutes and 0x80` missed 256–383 min.
    return if (minutes >= 0x80) {
        byteArrayOf(((minutes / 60) or 0x80).toByte(), (minutes % 60).toByte())
    } else {
        byteArrayOf(minutes.toByte(), (seconds % 60).toByte())
    }
}

private fun speedBytes(speedLevel: Int, reverse: Boolean): ByteArray {
    val raw = speedLevel * RAW_SPEED_PER_LEVEL
    return byteArrayOf((if (raw == 0) 0 else if (reverse) 2 else 1).toByte(), raw.toByte())
}

private fun cleanBytes(speedLevel: Int) = byteArrayOf(CLEAN_TYPE.toByte(), (speedLevel * RAW_SPEED_PER_LEVEL).toByte())

private fun profile(
    durationS: Int,
    tempC: Int,
    speed: ByteArray, // [type, raw]
    cycle: Int = 10,
    ratio: Int = 10,
    keepWarm: Boolean = false,
): ByteArray {
    val d = hex(DEFAULT_PROFILE)
    d[0] = 0x07
    for (i in 0 until PHASES) { // no phase runs unless it gets a duration
        d[PHASE_BASE + i * PHASE_STRIDE + 1] = 0
        d[PHASE_BASE + i * PHASE_STRIDE + 2] = 0
    }
    val time = duration(durationS)
    time.copyInto(d, 8) // total
    time.copyInto(d, PHASE_BASE + 1)
    d[PHASE_BASE + 4] = tempC.toByte()
    speed.copyInto(d, PHASE_BASE + 8)
    d[PHASE_BASE + 10] = cycle.toByte()
    d[PHASE_BASE + 11] = ratio.toByte()
    if (keepWarm) {
        d[7] = 0x01 // header flag of the stock app's keep-warm mode
        d[PHASE_BASE + 6] = 6 // power cycle
        d[PHASE_BASE + 7] = 6 // power rate
    }
    val crc = crc16(d, d.size - 2)
    d[d.size - 2] = (crc shr 8).toByte()
    d[d.size - 1] = crc.toByte()
    return d
}

/** The START payload for a job. Throws [ControlError] when the job breaks a limit. */
fun buildProfile(job: Job): ByteArray {
    if (job.durationS !in 1..MAX_DURATION_S) throw ControlError("Dauer 1 s bis 24 h.")
    if (job.tempC != null && job.tempC !in 0..MAX_TEMP_C) throw ControlError("Temperatur höchstens $MAX_TEMP_C °C.")
    if (job.speedLevel != null && job.speedLevel !in 0..SPEED_LEVELS) throw ControlError("Stufe höchstens 10.")
    if ((job.name?.length ?: 0) > MAX_NAME) throw ControlError("Name zu lang.")
    return when (job.mode) {
        "manual", in INSERT_MAX_SPEED.keys -> {
            val temp = job.tempC?.takeIf { it > 0 }
            val speed = job.speedLevel?.takeIf { it > 0 }
            checkClamps(temp, speed)
            checkInsert(job.mode, speed)
            if (temp == null && speed == null) throw ControlError("Weder Temperatur noch Stufe gewählt.")
            profile(job.durationS, temp ?: 0, speedBytes(speed ?: 0, job.reverse))
        }
        "keep_warm" -> {
            val temp = job.tempC?.takeIf { it > 0 } ?: 70
            if (temp !in KEEP_WARM_MIN_C..KEEP_WARM_MAX_C) {
                throw ControlError("Warmhalten nur $KEEP_WARM_MIN_C–$KEEP_WARM_MAX_C °C, nicht $temp")
            }
            profile(job.durationS, temp, speedBytes(0, false), keepWarm = true)
        }
        "knead" -> profile(job.durationS, 0, speedBytes(job.dough.level, true), PULSE_CYCLE_S, job.dough.onS)
        "clean" -> {
            val temp = job.tempC?.takeIf { it > 0 }
            val speed = job.speedLevel?.takeIf { it > 0 } ?: throw ControlError("Reinigen braucht eine Stufe.")
            checkClamps(temp, speed)
            profile(job.durationS, temp ?: 0, cleanBytes(speed), PULSE_CYCLE_S, CLEAN_ON_S)
        }
        else -> throw ControlError("Unbekannter Modus.")
    }
}

/** RUN_TEMP: [°C], 0 = heater off. Checked against the speed that is running. */
fun runTempPayload(tempC: Int, speedLevel: Int?): ByteArray {
    checkClamps(tempC.takeIf { it != 0 }, speedLevel)
    return byteArrayOf(tempC.toByte())
}

/** RUN_SPEED: [type, raw]. Checked against the temperature that is set. */
fun runSpeedPayload(speedLevel: Int, reverse: Boolean, tempC: Int?): ByteArray {
    checkClamps(tempC, speedLevel)
    return speedBytes(speedLevel, reverse)
}

fun runDurationPayload(seconds: Int) = duration(seconds)

/** PROCEED after a pause: [duration b0, b1, °C, speed type, raw]. */
fun proceedPayload(durationS: Int, tempC: Int?, speedLevel: Int?, reverse: Boolean, clean: Boolean = false): ByteArray {
    checkClamps(tempC?.takeIf { it != 0 }, speedLevel)
    return duration(durationS) + byteArrayOf((tempC ?: 0).toByte()) + if (clean) cleanBytes(speedLevel ?: 0) else speedBytes(speedLevel ?: 0, reverse)
}
