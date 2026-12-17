package io.github.nikor30.opencook.driver

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** What the cooker is doing, as the screens and the API see it. */
data class CookerState(
    val reachable: Boolean = false,
    val status: Int = Code.STANDBY,
    val job: Job? = null,
    val remainingS: Int? = null,
    val fault: Int = 0,
    val weightG: Int = 0,
    val tempC: Int = 0,
    val motorRpm: Int = 0,
    val motorDir: Int = 0,
    val heating: Boolean = false,
    val elapsedS: Int = 0,
) {
    val phase: Phase
        get() = when {
            !reachable -> Phase.OFFLINE
            fault != 0 || status == Code.ERROR -> Phase.ERROR
            status == Code.COOKING || status == Code.KEEP_WARM || status == Code.TURBO -> Phase.RUNNING
            status == Code.PAUSED -> Phase.PAUSED
            status == Code.LOCKING -> Phase.LOCKING
            status == Code.FINISHED -> Phase.DONE
            else -> Phase.IDLE
        }
    val active get() = phase == Phase.RUNNING || phase == Phase.PAUSED || phase == Phase.LOCKING
}

enum class Phase { OFFLINE, IDLE, LOCKING, RUNNING, PAUSED, DONE, ERROR }

/**
 * Owns the wire to the MCU. One thread does all the talking: it polls the status five times a
 * second and runs the commands in between, so nothing interleaves on the line.
 *
 * Presence (hard rule) is the caller's business, see [Control]. The device limits are enforced
 * here again, whatever the caller sends.
 */
class Cooker(private val open: () -> Link, private val pollMs: Long = 200, private val dryHoldMs: Long = DRY_HOLD_MS) {
    private val io = Executors.newSingleThreadScheduledExecutor { Thread(it, "serial").apply { isDaemon = true } }
    private var link: Link? = null
    private var last: Status? = null
    private var retryAt = 0L
    private var lastGood = 0L
    private var quietUntil = 0L

    // The values that are running; changes are clamped against them.
    private var runTemp: Int? = null
    private var runSpeed = 0

    @Volatile var enabled = true // off while another app owns the port
    @Volatile var fast = false // someone watches the scale: read twice as often while nothing cooks

    @Volatile var state = CookerState()
        private set
    val job get() = state.job
    var onChange: () -> Unit = {}

    // Each tare moves the MCU's zero; adding what was on the scale keeps one fixed zero here, so the
    // weight in the pot stays known across tares. 0 after [tare] with an empty plate.
    @Volatile var zeroG = 0
    var onZero: (Int) -> Unit = {}
    val plateG get() = state.weightG + zeroG // on the plate, counted from the fixed zero

    // The scale watches heated runs: pot + lid from the calibration, so plateG − emptyG is the food.
    // Runs over LONG_RUN_S only start with it and stop when the pot boils down (user rule 17.12.).
    @Volatile var emptyG: Int? = null
    var onDry: (stopped: Boolean, leftG: Int, fillG: Int) -> Unit = { _, _, _ -> }
    private var fillG = 0 // food at the start of the heated run, 0 = not watched
    private var lowSince = 0L
    private var dryTold = false
    val contentsG get() = emptyG?.let { plateG - it }

    fun start() {
        io.execute(::loop)
    }

    private fun loop() {
        poll()
        runCatching { io.schedule(::loop, if (fast && state.job == null) pollMs / 2 else pollMs, TimeUnit.MILLISECONDS) } // refused once closed
    }

    fun close() {
        io.shutdownNow()
        drop()
    }

    /** The port setting changed: open it anew. */
    fun reconnect() {
        io.execute {
            drop()
            retryAt = 0
        }
    }

    private fun now() = System.nanoTime() / 1_000_000

    private fun wire(): Link {
        link?.let { return it }
        if (now() < retryAt) throw IOException("Gerät nicht verbunden")
        retryAt = now() + RETRY_MS
        return open().also { link = it }
    }

    private fun drop() {
        link?.close()
        link = null
    }

    private fun status(timeoutMs: Long = 500): Status {
        val reply = wire().request(Method.STATUS_SET, timeoutMs = timeoutMs)
        if (reply.method != Method.STATUS_DATA) throw IOException("unerwartete Antwort ${reply.method}")
        return parseStatus(reply.data)
    }

    private fun poll() {
        val before = state
        state = try {
            read()
        } catch (e: Exception) {
            if (e !is SocketTimeoutException) drop()
            // One lost reply is not a lost cooker: keep the last reading for a moment.
            if (before.reachable && enabled && now() - lastGood < OFFLINE_AFTER_MS) before else CookerState()
        }
        if (state != before) onChange()
        watch()
    }

    private fun watch() {
        val job = state.job
        val left = contentsG
        if (fillG <= 0 || job == null || runTemp == null || left == null || state.phase != Phase.RUNNING || left >= fillG * DRY_SHARE) {
            lowSince = 0
            return
        }
        if (lowSince == 0L) lowSince = now()
        if (now() - lowSince < dryHoldMs || dryTold) return // the motor shakes the scale: only a lasting drop counts
        dryTold = true
        val stop = job.durationS > LONG_RUN_S
        if (stop) {
            runCatching { send("Stopp", Method.STOP) } // on the serial thread already: no call()
            setJob(null)
            quietUntil = 0
        }
        onDry(stop, left, fillG)
    }

    /** Heat beyond LONG_RUN_S only with a calibrated scale and something in the pot to watch. */
    private fun watchFrom(durationS: Int, heated: Boolean) {
        val left = contentsG
        if (heated && durationS > LONG_RUN_S) {
            if (left == null) throw ControlError("Heizen über 4 h nur mit eingemessener Waage (Einstellungen → Anzeige).")
            if (left < MIN_FILL_G) throw ControlError("Für Heizen über 4 h zeigt die Waage zu wenig im Topf ($left g). Topf und Deckel drauf? Sonst Waage neu einmessen.")
        }
        if (heated && (fillG <= 0 || left != null && left > fillG)) fillG = left?.takeIf { it >= MIN_WATCH_G } ?: 0
        if (!heated) fillG = 0
        lowSince = 0
        dryTold = false
    }

    private fun read(): CookerState {
        if (!enabled) {
            drop()
            last = null
            return CookerState()
        }
        val s = try {
            status()
        } catch (e: SocketTimeoutException) {
            // Silent while it locks the lid: keep the last readings and say so.
            val known = last
            if (known == null || now() > quietUntil) throw e
            return view(known.copy(status = Code.LOCKING, errorCode = 0), state.job)
        }
        last = s
        lastGood = now()
        // Standby after the quiet window: the run ended or was stopped on the device.
        val job = if (s.status == Code.STANDBY && now() > quietUntil) null else state.job
        return view(s, job)
    }

    private fun view(s: Status, job: Job?): CookerState {
        val running = s.status in RUNNING
        return CookerState(
            reachable = true,
            status = s.status,
            job = job,
            // `elapsed` counts the seconds of the phase and restarts after a change of duration.
            remainingS = if (job != null && running) maxOf(0, job.durationS - s.elapsedS) else null,
            fault = s.errorCode,
            weightG = s.weightG,
            tempC = s.tempC,
            motorRpm = s.motorRpm,
            motorDir = s.motorDir,
            heating = s.heaterGear > 0,
            elapsedS = s.elapsedS,
        )
    }

    // ---- commands: block the caller, run on the serial thread ----

    private fun <T> call(block: () -> T): T = try {
        if (!enabled) throw ControlError("Die Steuerung ist gerade abgeschaltet.")
        io.submit(Callable { block().also { poll() } }).get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    private fun send(action: String, method: Int, data: ByteArray = ByteArray(0)) {
        val reply = try {
            wire().request(method, data)
        } catch (e: IOException) {
            drop()
            throw ControlError("$action: Das Gerät antwortet nicht.")
        }
        if (reply.method == Method.FAIL) throw ControlError("$action: Das Gerät lehnt ab.")
    }

    private fun ask(action: String): Status = try {
        status(2000).also { last = it }
    } catch (e: IOException) {
        drop()
        throw ControlError("$action: Das Gerät antwortet nicht.")
    }

    private fun setJob(job: Job?) {
        state = state.copy(job = job)
    }

    /** Throws if the limits forbid the job; sends nothing. */
    fun check(job: Job) {
        buildProfile(job)
    }

    fun start(job: Job) {
        val profile = buildProfile(job)
        call {
            val s = ask("Start")
            if (s.errorCode != 0) throw ControlError("Das Gerät meldet Fehler ${s.errorCode}.")
            if (s.status == Code.FINISHED) {
                send("Start", Method.STOP) // acknowledge the finished run first
            } else if (s.status != Code.STANDBY) {
                throw ControlError("Das Gerät läuft bereits.")
            }
            val set = job.tempC?.takeIf { it > 0 }
            fillG = 0
            watchFrom(job.durationS, job.mode != "knead" && (set != null || job.mode == "keep_warm"))
            send("Start", Method.START, profile)
            when (job.mode) {
                "knead" -> {
                    runTemp = null
                    runSpeed = KNEAD_LEVEL
                    setJob(job.copy(tempC = null, speedLevel = null, reverse = false))
                }
                "keep_warm" -> {
                    runTemp = set ?: 70
                    runSpeed = 0
                    setJob(job.copy(tempC = runTemp, speedLevel = null, reverse = false))
                }
                else -> {
                    runTemp = set
                    runSpeed = job.speedLevel ?: 0
                    setJob(job.copy(tempC = set, speedLevel = runSpeed.takeIf { it > 0 }, reverse = job.reverse && runSpeed > 0))
                }
            }
            quietUntil = now() + SILENCE_GRACE_MS
        }
    }

    /** Never refused: repeated while the MCU is silent (lid lock). */
    fun stop() = call {
        val deadline = now() + STOP_RETRY_MS
        while (true) {
            try {
                send("Stopp", Method.STOP)
                break
            } catch (e: ControlError) {
                if (now() > deadline) throw e
                retryAt = 0
                Thread.sleep(500)
            }
        }
        setJob(null)
        quietUntil = 0
    }

    fun pause() = call { send("Pause", Method.PAUSE) }

    fun resume() = call {
        val job = state.job ?: throw ControlError("Es gibt keinen pausierten Lauf von OpenCook.")
        send("Fortsetzen", Method.PROCEED, proceedPayload(job.durationS, runTemp, runSpeed, job.reverse))
        quietUntil = now() + SILENCE_GRACE_MS
    }

    /** [empty]: nothing is on the plate, this becomes the fixed zero. */
    fun tare(empty: Boolean = false) = call {
        val before = state.weightG
        send("Tara", Method.TARE)
        zeroG = if (empty) 0 else zeroG + before
        onZero(zeroG)
        // Seen live: the first tare is sometimes ignored, so look and repeat once.
        if (abs(ask("Tara").weightG) > 2) send("Tara", Method.TARE)
    }

    fun adjust(change: Change) {
        change.validate()
        call {
            var job = state.job ?: throw ControlError("Es läuft kein von OpenCook gestarteter Lauf.")
            checkInsert(job.mode, change.speedLevel)
            val heatAfter = if (change.tempC != null) change.tempC > 0 else runTemp != null
            if (change.durationS != null || change.tempC != null) watchFrom(change.durationS ?: job.durationS, heatAfter)
            if (job.mode != "manual" && job.mode !in INSERT_MAX_SPEED && (change.durationS == null || change.tempC != null || change.speedLevel != null || change.reverse != null)) {
                throw ControlError("In diesem Programm lässt sich nur die Dauer ändern.")
            }
            val speed = change.speedLevel ?: runSpeed
            val reverse = change.reverse ?: job.reverse
            val setSpeed = {
                if (speed != runSpeed || reverse != job.reverse) {
                    send("Stufe", Method.RUN_SPEED, runSpeedPayload(speed, reverse, runTemp))
                    runSpeed = speed
                    job = job.copy(speedLevel = speed.takeIf { it > 0 }, reverse = reverse)
                    setJob(job)
                }
            }
            // Hotter and slower in one go: slow down first, or the limit refuses the heat.
            if (speed < runSpeed) setSpeed()
            if (change.tempC != null && change.tempC != (runTemp ?: 0)) {
                send("Temperatur", Method.RUN_TEMP, runTempPayload(change.tempC, runSpeed))
                runTemp = change.tempC.takeIf { it > 0 }
                job = job.copy(tempC = runTemp)
                setJob(job)
            }
            setSpeed()
            if (change.durationS != null) {
                send("Dauer", Method.RUN_DURATION, runDurationPayload(change.durationS))
                setJob(job.copy(durationS = change.durationS))
            }
        }
    }

    companion object {
        private const val RETRY_MS = 2000L
        private const val OFFLINE_AFTER_MS = 3000L
        const val SILENCE_GRACE_MS = 15_000L // lid lock: silent for up to ~10 s after START / PROCEED
        private const val STOP_RETRY_MS = 12_000L
        const val DRY_SHARE = 0.4 // less than 40 % of the food left: boiled down
        const val DRY_HOLD_MS = 30_000L
        const val MIN_FILL_G = 200 // long heated runs need at least this much in the pot
        private const val MIN_WATCH_G = 100
        private val RUNNING = setOf(Code.COOKING, Code.KEEP_WARM, Code.PAUSED, Code.LOCKING)
    }
}
