package io.github.nikor30.opencook

import io.github.nikor30.opencook.driver.Change
import io.github.nikor30.opencook.driver.Control
import io.github.nikor30.opencook.driver.ControlError
import io.github.nikor30.opencook.driver.Cooker
import io.github.nikor30.opencook.driver.Job
import io.github.nikor30.opencook.driver.Link
import io.github.nikor30.opencook.driver.Phase
import io.github.nikor30.opencook.driver.buildProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Collections
import kotlin.concurrent.thread

/**
 * The engine against the Python simulator (hard rule: simulator first, then the real cooker).
 * Needs the project's venv; skipped without it.
 */
class CookerTest {
    private val repo = File("../..").canonicalFile
    private lateinit var simulator: Process
    private lateinit var cooker: Cooker
    private lateinit var control: Control
    private val commands = Collections.synchronizedList(mutableListOf<String>())

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Before fun startSimulator() {
        val python = File(repo, ".venv/bin/python")
        assumeTrue("no venv at $python", python.canExecute())
        simulator = ProcessBuilder(python.path, File(repo, "tools/simulator.py").path)
            .apply { environment()["PYTHONPATH"] = File(repo, "core").path }
            .redirectErrorStream(true)
            .start()
        val out = simulator.inputStream.bufferedReader()
        val port = out.readLine().removePrefix("port ").toInt()
        thread(isDaemon = true) { out.forEachLine { commands += it } }
        cooker = Cooker({ Link.open("tcp:127.0.0.1:$port") }, pollMs = 40, dryHoldMs = 300)
        control = Control(cooker)
        cooker.start()
        await("simulator reachable") { cooker.state.reachable }
    }

    @After fun stopSimulator() {
        if (::cooker.isInitialized) cooker.close()
        if (::simulator.isInitialized) simulator.destroy()
    }

    private fun await(what: String, seconds: Int = 5, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + seconds * 1000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("timed out: $what; state ${cooker.state}")
            Thread.sleep(20)
        }
    }

    private fun sent(method: String) = commands.filter { it.startsWith("$method ") }.map { it.substring(3) }

    /** The simulator reports what it received a moment later. */
    private fun awaitCommands(count: Int) = await("$count commands, got $commands") { commands.size >= count }

    @Test fun aRunOnTheCookersOwnScreen() {
        assertEquals(253, cooker.state.weightG)
        cooker.tare()
        await("tare") { cooker.state.weightG == 0 }
        assertEquals(253, cooker.plateG) // the fixed zero keeps what stood on the plate

        val job = Job(durationS = 300, tempC = 70, speedLevel = 10, name = "Test")
        cooker.start(job)
        await("running") { cooker.state.phase == Phase.RUNNING }
        awaitCommands(2)
        assertEquals(listOf(buildProfile(job).hex()), sent("80"))
        assertEquals(job, cooker.job)
        await("counting down") { (cooker.state.remainingS ?: 300) < 300 }
        assertThrows(ControlError::class.java) { cooker.start(job) } // already running

        // Hotter than 80 °C with a slower blade in one change: the blade must slow down first.
        cooker.adjust(Change(tempC = 100, speedLevel = 6))
        awaitCommands(4)
        assertEquals(listOf("88 011e", "87 64"), commands.filter { it.startsWith("88") || it.startsWith("87") })
        assertThrows(ControlError::class.java) { cooker.adjust(Change(speedLevel = 8)) } // too fast when hot
        assertEquals(Job(durationS = 300, tempC = 100, speedLevel = 6, name = "Test"), cooker.job)

        cooker.pause()
        await("paused") { cooker.state.phase == Phase.PAUSED }
        cooker.resume()
        await("running again") { cooker.state.phase == Phase.RUNNING }
        awaitCommands(6)
        assertEquals(listOf("050064011e"), sent("85"))

        cooker.stop()
        await("idle") { cooker.state.phase == Phase.IDLE && cooker.job == null }
    }

    @Test fun limitsAreRefusedBeforeAnythingIsSent() {
        assertThrows(ControlError::class.java) { cooker.start(Job(durationS = 60, tempC = 100, speedLevel = 8)) }
        assertThrows(ControlError::class.java) { cooker.start(Job(durationS = 60)) }
        assertThrows(ControlError::class.java) { cooker.start(Job(durationS = 60, tempC = 160)) }
        Thread.sleep(200)
        assertTrue(commands.isEmpty())
    }

    @Test fun fromTheNetworkHeatAndBladeWaitForTheScreen() {
        val job = Job(durationS = 5, speedLevel = 4)
        assertTrue(control.requestStart(job, "Home Assistant"))
        Thread.sleep(200)
        assertNull(cooker.job)
        assertTrue(sent("80").isEmpty())
        assertEquals("Home Assistant", control.pending!!.source)

        control.reject()
        assertNull(control.pending)
        assertThrows(ControlError::class.java) { control.confirm() }

        control.requestStart(job, "Home Assistant")
        control.confirm()
        await("running") { cooker.state.phase == Phase.RUNNING }

        assertFalse(control.requestAdjust(Change(speedLevel = 2), "Home Assistant")) // down: at once
        assertEquals(2, cooker.job!!.speedLevel)
        assertTrue(control.requestAdjust(Change(speedLevel = 6), "Home Assistant")) // up: waits
        assertEquals(2, cooker.job!!.speedLevel)
        assertNotNull(control.pending)

        control.stop() // from anywhere, and it withdraws what was waiting
        assertNull(control.pending)
        await("idle") { cooker.state.phase == Phase.IDLE }
    }

    private fun weigh(grams: Int) {
        simulator.outputStream.apply { write("weight $grams\n".toByteArray()); flush() }
        await("scale shows $grams g") { cooker.state.weightG == grams }
    }

    @Test fun aRestartOfTheMcuKeepsTheFixedZero() {
        cooker.tare(empty = true)
        weigh(2400) // pot, lid and food
        cooker.tare() // someone zeroes for the next ingredient
        await("tared") { cooker.state.weightG == 0 }
        weigh(300)
        assertEquals(2700, cooker.plateG)
        simulator.outputStream.apply { write("restart\n".toByteArray()); flush() }
        await("back after the restart", seconds = 8) { cooker.state.reachable && cooker.state.weightG == 0 && cooker.scaleLog().any { it.note != null && it.note!!.startsWith("Steuer") } }
        assertEquals(2700, cooker.plateG) // carries on from the logged value
        assertTrue(cooker.scaleLog().size > 1)
    }

    @Test fun longHeatOnlyWithTheScaleAsAWatch() {
        val long = Job(durationS = 5 * 3600, tempC = 90, speedLevel = 2)
        assertThrows(ControlError::class.java) { cooker.start(long) } // not calibrated
        cooker.tare(empty = true)
        cooker.emptyG = 0 // shortcut: pot and lid weigh nothing here
        weigh(150)
        assertThrows(ControlError::class.java) { cooker.start(long) } // too little to watch
        assertTrue(sent("80").isEmpty())

        val dried = Collections.synchronizedList(mutableListOf<Triple<Boolean, Int, Int>>())
        cooker.onDry = { stop, left, fill -> dried += Triple(stop, left, fill) }
        weigh(1000)
        cooker.start(long)
        await("running") { cooker.state.phase == Phase.RUNNING }
        weigh(500) // half gone: still fine
        Thread.sleep(500)
        assertTrue(dried.isEmpty())
        weigh(300) // under 40 %, and it lasts: off
        await("stopped by the watch") { cooker.job == null && sent("82").isNotEmpty() }
        assertEquals(listOf(Triple(true, 300, 1000)), dried.toList())
    }

    private fun freeze(ms: Long, meanwhile: () -> Unit = {}) {
        val pid = Process::class.java.getMethod("pid").invoke(simulator).toString() // not in the Android API this compiles against
        fun signal(name: String) = ProcessBuilder("kill", "-$name", pid).start().waitFor()
        signal("STOP")
        Thread.sleep(ms)
        meanwhile()
        signal("CONT")
    }

    @Test fun aLostConnectionDoesNotForgetTheRun() {
        cooker.start(Job(durationS = 600, speedLevel = 2, name = "Suppe"))
        await("running") { cooker.state.phase == Phase.RUNNING }
        cooker.adjust(Change(durationS = 600)) // past the lid lock: from here silence counts
        Thread.sleep(16_000) // its grace
        freeze(5_000) {
            assertEquals(Phase.OFFLINE, cooker.state.phase)
            assertEquals("Suppe", cooker.state.job?.name)
        }
        await("back", seconds = 8) { cooker.state.phase == Phase.RUNNING }
        assertNotNull(cooker.state.remainingS)
        cooker.stop()
    }

    @Test fun theWatchStopsAsSoonAsTheCookerListensAgain() {
        cooker.tare(empty = true)
        cooker.emptyG = 0
        weigh(1000)
        val dried = Collections.synchronizedList(mutableListOf<Boolean>())
        cooker.onDry = { stop, _, _ -> dried += stop }
        cooker.start(Job(durationS = 5 * 3600, tempC = 90, speedLevel = 2))
        await("running") { cooker.state.phase == Phase.RUNNING }
        weigh(300)
        freeze(2_500)
        await("stopped", seconds = 12) { sent("82").isNotEmpty() && cooker.job == null }
        assertEquals(listOf(true), dried.toList())
    }

    @Test fun aRefusedChangeLeavesTheWatchOn() {
        cooker.tare(empty = true)
        cooker.emptyG = 0
        weigh(1000)
        cooker.start(Job(mode = "keep_warm", durationS = 5 * 3600, tempC = 70))
        await("running") { cooker.state.phase == Phase.RUNNING }
        assertThrows(ControlError::class.java) { cooker.adjust(Change(tempC = 0)) }
        weigh(300)
        await("stopped by the watch") { cooker.job == null && sent("82").isNotEmpty() }
    }

    @Test fun startingTheTimeAnewFromElsewhereWaits() {
        cooker.start(Job(durationS = 300, speedLevel = 2))
        await("counting") { (cooker.state.remainingS ?: 300) < 299 }
        assertTrue(control.requestAdjust(Change(durationS = 300), "Home Assistant")) // longer than what is left
        val shown = control.pending
        control.requestAdjust(Change(speedLevel = 6), "Home Assistant")
        assertThrows(ControlError::class.java) { control.confirm(shown) } // another request took its place
        assertEquals(2, cooker.job!!.speedLevel)
        cooker.stop()
    }

    @Test fun shortHeatIsOnlyReported() {
        cooker.tare(empty = true)
        cooker.emptyG = 0
        weigh(1000)
        val dried = Collections.synchronizedList(mutableListOf<Boolean>())
        cooker.onDry = { stop, _, _ -> dried += stop }
        cooker.start(Job(durationS = 3600, tempC = 100, speedLevel = 2))
        await("running") { cooker.state.phase == Phase.RUNNING }
        weigh(150)
        await("reported") { dried.isNotEmpty() }
        Thread.sleep(300)
        assertEquals(listOf(false), dried.toList())
        assertNotNull(cooker.job)
        assertThrows(ControlError::class.java) { cooker.adjust(Change(durationS = 6 * 3600)) } // 150 g: too little for a long run
        cooker.stop()
    }

    @Test fun aFinishedRunIsAcknowledgedByTheNextStart() {
        cooker.start(Job(durationS = 5, speedLevel = 2))
        await("done", seconds = 10) { cooker.state.phase == Phase.DONE }
        cooker.start(Job(mode = "keep_warm", durationS = 600))
        await("running") { cooker.state.phase == Phase.RUNNING }
        assertEquals(70, cooker.job!!.tempC)
        assertThrows(ControlError::class.java) { cooker.adjust(Change(tempC = 75)) } // duration only
        cooker.adjust(Change(durationS = 300))
        cooker.stop()
    }

    @Test fun pendingRequestsExpire() {
        var now = 1_000L
        val timed = Control(cooker) { now }
        timed.requestStart(Job(durationS = 60, speedLevel = 2), "Test")
        now += Control.PENDING_MS - 1
        assertNotNull(timed.pending)
        now += 2
        assertNull(timed.pending)
    }
}
