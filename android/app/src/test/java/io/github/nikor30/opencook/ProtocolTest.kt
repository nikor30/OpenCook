package io.github.nikor30.opencook

import io.github.nikor30.opencook.driver.ControlError
import io.github.nikor30.opencook.driver.Dough
import io.github.nikor30.opencook.driver.Job
import io.github.nikor30.opencook.driver.buildProfile
import io.github.nikor30.opencook.driver.decodeFrame
import io.github.nikor30.opencook.driver.encodeFrame
import io.github.nikor30.opencook.driver.hex
import io.github.nikor30.opencook.driver.parseStatus
import io.github.nikor30.opencook.driver.proceedPayload
import io.github.nikor30.opencook.driver.runDurationPayload
import io.github.nikor30.opencook.driver.runSpeedPayload
import io.github.nikor30.opencook.driver.runTempPayload
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Kotlin driver must build exactly what the Python driver builds (tools/android_vectors.py). */
class ProtocolTest {
    private val vectors = JSONObject(javaClass.getResource("/vectors.json")!!.readText())

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.int(key: String): Int? = if (isNull(key)) null else getInt(key)

    /** The hex a builder produced, or "error" when it refused. */
    private fun attempt(build: () -> ByteArray) = try {
        build().hex()
    } catch (_: ControlError) {
        "error"
    }

    private fun expected(v: JSONObject) = if (v.has("error")) "error" else v.getString("hex")

    /** An insert on the blades caps the level; otherwise it is a manual run, byte for byte. */
    @Test fun insertsCapTheSpeed() {
        assertEquals(buildProfile(Job(durationS = 180, speedLevel = 10)).hex(), buildProfile(Job("whisk", 180, speedLevel = 10)).hex())
        assertEquals("error", attempt { buildProfile(Job("whisk", 180, speedLevel = 11)) })
        assertEquals("error", attempt { buildProfile(Job("gentle", 600, 95, 3, reverse = true)) })
        assertEquals(buildProfile(Job(durationS = 600, tempC = 95, speedLevel = 2, reverse = true)).hex(), buildProfile(Job("gentle", 600, 95, 2, reverse = true)).hex())
    }

    /** Every dough is pushed in reverse (type 2), in pulses of at most 4 of 6 s, and never heated. */
    @Test fun kneadingTurnsBackwards() {
        for (d in Dough.entries) {
            val p = buildProfile(Job("knead", d.seconds, 100, 20, dough = d))
            assertEquals(d.name, listOf(2, d.level * 5, 6, d.onS), p.slice(36..39).map { it.toInt() })
            assertEquals(0, p[32].toInt())
        }
    }

    @Test fun cleaningChangesDirectionWithinTheHotLimit() {
        assertEquals(listOf(3, 60, 6, 4), buildProfile(Job("clean", 90, 60, 12)).slice(36..39).map { it.toInt() })
        assertEquals("error", attempt { buildProfile(Job("clean", 90, 100, 12)) })
        assertEquals("error", attempt { buildProfile(Job("clean", 90, 60)) })
        assertEquals(3, proceedPayload(90, 60, 12, false, clean = true)[3].toInt())
    }

    @Test fun frames() {
        for (v in vectors.getJSONArray("frames").objects()) {
            assertEquals(v.getString("hex"), encodeFrame(v.getInt("method"), hex(v.getString("data")), v.getInt("index")).hex())
        }
    }

    @Test fun statusFromTheRealDevice() {
        for (v in vectors.getJSONArray("status").objects()) {
            val frame = decodeFrame(hex(v.getString("hex")))
            assertEquals(0x21, frame.method)
            val s = parseStatus(frame.data)
            assertEquals(v.toString(), v.getInt("status"), s.status)
            assertEquals(v.toString(), v.getInt("temp_c"), s.tempC)
            assertEquals(v.toString(), v.getInt("weight_g"), s.weightG)
            assertEquals(v.toString(), v.getInt("motor_rpm"), s.motorRpm)
            assertEquals(v.toString(), v.getInt("motor_dir"), s.motorDir)
            assertEquals(v.toString(), v.getInt("error_code"), s.errorCode)
            assertEquals(v.toString(), v.getInt("elapsed_s"), s.elapsedS)
            assertEquals(v.toString(), v.getBoolean("heating"), s.heaterGear > 0)
        }
    }

    @Test fun profilesAndLimits() {
        for (v in vectors.getJSONArray("profiles").objects()) {
            val j = v.getJSONObject("job")
            val job = Job(
                mode = j.optString("mode", "manual"),
                durationS = j.getInt("duration_s"),
                tempC = j.int("temp_c").takeIf { j.has("temp_c") },
                speedLevel = j.int("speed_level").takeIf { j.has("speed_level") },
                reverse = j.optBoolean("reverse"),
            )
            assertEquals(j.toString(), expected(v), attempt { buildProfile(job) })
        }
    }

    @Test fun changesWhileRunning() {
        for (v in vectors.getJSONArray("run_temp").objects()) {
            assertEquals(v.toString(), expected(v), attempt { runTempPayload(v.getInt("temp_c"), v.int("speed_level")) })
        }
        for (v in vectors.getJSONArray("run_speed").objects()) {
            assertEquals(v.toString(), expected(v), attempt { runSpeedPayload(v.getInt("speed_level"), v.getBoolean("reverse"), v.int("temp_c")) })
        }
        for (v in vectors.getJSONArray("run_duration").objects()) {
            assertEquals(v.getString("hex"), runDurationPayload(v.getInt("duration_s")).hex())
        }
        for (v in vectors.getJSONArray("proceed").objects()) {
            assertEquals(v.getString("hex"), proceedPayload(v.getInt("duration_s"), v.int("temp_c"), v.int("speed_level"), v.getBoolean("reverse")).hex())
        }
    }
}
