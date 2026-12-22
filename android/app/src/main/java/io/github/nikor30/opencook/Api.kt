package io.github.nikor30.opencook

import android.os.Handler
import android.os.Looper
import android.util.Log
import fi.iki.elonen.NanoHTTPD
import io.github.nikor30.opencook.driver.Change
import io.github.nikor30.opencook.driver.Code
import io.github.nikor30.opencook.driver.Control
import io.github.nikor30.opencook.driver.ControlError
import io.github.nikor30.opencook.driver.CookerState
import io.github.nikor30.opencook.driver.INSERT_MAX_SPEED
import io.github.nikor30.opencook.driver.Job
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.DataInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * The cooker's API on the network, with the same paths and JSON as the OpenCook core, so the
 * Home Assistant integration can talk to the cooker directly.
 *
 * Nobody on the network is "at the cooker": a start, a resume or turning something up only
 * becomes a request that waits on the screen (202), and nothing here can confirm it.
 */
class Api(port: Int, private val control: Control, private val radio: Radio, private val sony: Sony) : NanoHTTPD(port) {
    private val cooker = control.cooker
    private val main = Handler(Looper.getMainLooper())

    override fun serve(session: IHTTPSession): Response = try {
        route(session)
    } catch (e: ControlError) {
        error(Response.Status.CONFLICT, e.message)
    } catch (e: JSONException) {
        error(Response.Status.BAD_REQUEST, "Ungültige Anfrage.")
    } catch (e: Exception) {
        error(Response.Status.INTERNAL_ERROR, "Interner Fehler.")
    }

    private fun route(s: IHTTPSession): Response {
        val path = s.uri.trimEnd('/')
        if (s.method == Method.GET) {
            if (path.startsWith("/radio/")) return radio(s, path.removePrefix("/radio/").toIntOrNull())
            return when (path) {
                "/api/state" -> json(stateJson(cooker.state))
                "/api/control" -> view()
                "/api/scale" -> json(scaleJson())
                "/api/radio" -> json(onMain(radio::json))
                "/api/sony" -> json(onMain(sony::json))
                else -> error(Response.Status.NOT_FOUND, "Nicht gefunden.")
            }
        }
        // Heat and blade: leave a trace of who asked for what.
        Log.i("OpenCook", "${s.method} $path from ${s.remoteIpAddress}")
        val body = body(s)
        val source = body.optString("source", "Fernzugriff")
        return when ("${s.method} $path") {
            "POST /api/control/start" -> view(control.requestStart(job(body), source))
            "POST /api/control/resume" -> view(control.requestResume(source))
            "PUT /api/control/run" -> view(control.requestAdjust(change(body), source))
            "POST /api/control/confirm" -> error(Response.Status.FORBIDDEN, "Bestätigen geht nur am Gerät.")
            "DELETE /api/control/pending" -> view { control.reject() }
            "POST /api/control/stop" -> view { control.stop() }
            "POST /api/control/pause" -> view { cooker.pause() }
            "POST /api/control/tare" -> view { cooker.tare() }
            "POST /api/control/message" -> view {
                val text = body.getString("text")
                if (text.isBlank()) throw JSONException("empty")
                control.show(body.text("title"), text, body.int("duration_s") ?: 30)
            }
            "DELETE /api/control/message" -> view { control.dismiss() }
            // No heat and no blade: the radio obeys the network without asking at the cooker.
            "PUT /api/radio" -> json(onMain { tune(body); radio.json() })
            "PUT /api/sony" -> json(onMain { hifi(body); sony.json() })
            else -> error(Response.Status.NOT_FOUND, "Nicht gefunden.")
        }
    }

    /**
     * The cooker's own media player speaks only old TLS, which radio servers refuse: the app fetches the
     * stream with Android's network stack and hands it on in plain HTTP, only to the cooker itself.
     */
    private fun radio(s: IHTTPSession, index: Int?): Response {
        if (s.remoteIpAddress != "127.0.0.1") return error(Response.Status.FORBIDDEN, "Nur für das Gerät selbst.")
        val station = index?.let { radio.stations.getOrNull(it) } ?: return error(Response.Status.NOT_FOUND, "Nicht gefunden.")
        val connection = URL(station.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000 // a stalled stream ends here, and the player connects again
        connection.setRequestProperty("User-Agent", "OpenCook")
        connection.setRequestProperty("Icy-MetaData", "1") // the song titles, taken out again before the player
        if (connection.responseCode != 200) return error(Response.Status.BAD_REQUEST, "Sender antwortet nicht.")
        val every = connection.getHeaderField("icy-metaint")?.toIntOrNull() ?: 0
        val audio = if (every > 0) IcyStream(connection.inputStream, every, radio::heard) else connection.inputStream
        return newChunkedResponse(Response.Status.OK, connection.contentType ?: "audio/mpeg", audio)
    }

    private fun tune(b: JSONObject) {
        b.text("output")?.let { if (it in Radio.OUTPUTS) radio.outputTo(it) else throw ControlError("Diese Ausgabe gibt es nicht.") }
        b.text("station")?.let { name -> radio.play(radio.stations.firstOrNull { it.name == name } ?: throw ControlError("Diesen Sender gibt es nicht.")) }
        b.int("skip")?.let(radio::skip)
        b.flag("playing")?.let { if (it) radio.resume() else radio.stop() }
        if (!b.isNull("volume")) radio.volumeTo(((b.get("volume") as? Number) ?: throw JSONException("volume")).toFloat().coerceIn(0f, 1f))
    }

    private fun hifi(b: JSONObject) {
        // Asleep the hi-fi is not linked; asking it for Bluetooth sound wakes it, and it dials in again.
        if (b.flag("on") == true && !sony.linked) return radio.reach()
        if (!sony.linked) throw ControlError("Die Anlage ist nicht verbunden.")
        if (b.flag("on") == false) return sony.off()
        b.text("source")?.let { name ->
            when (name) {
                "bluetooth" -> sony.bluetooth()
                "off" -> sony.off()
                else -> sony.source(Sony.NAMES.entries.firstOrNull { it.value == name }?.key ?: throw ControlError("Diese Quelle gibt es nicht."))
            }
        }
        b.int("volume")?.let { sony.volumeTo(it) }
        b.int("preset")?.let(sony::preset)
        b.int("store")?.let { if (!sony.store(it)) throw ControlError("Dort lässt sich gerade nichts speichern.") }
        b.optJSONArray("swap")?.let { if (it.length() != 2 || !sony.swap(it.optInt(0), it.optInt(1))) throw ControlError("Diese Plätze lassen sich gerade nicht tauschen.") }
        b.optJSONArray("curve")?.let { list -> sony.curve((0 until list.length()).map(list::optInt)) }
        b.text("key")?.let { key -> sony.key(Sony.Key.entries.firstOrNull { it.name.equals(key, true) } ?: throw ControlError("Diese Taste gibt es nicht.")) }
        b.flag("clear_audio")?.let(sony::clearAudio) // first: while the hi-fi picks the sound itself, its equalizer rests
        b.int("eq")?.let(sony::eq)
        b.flag("wide")?.let(sony::wide)
        b.int("sleep")?.let(sony::sleep)
    }

    /** The radio and what the screen shows of it live on the main thread. */
    private fun <T> onMain(run: () -> T): T {
        val task = FutureTask(run)
        main.post(task)
        return try {
            task.get(5, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun body(s: IHTTPSession): JSONObject {
        val length = s.headers["content-length"]?.toIntOrNull() ?: 0
        if (length == 0) return JSONObject()
        if (length > MAX_BODY) throw JSONException("too long")
        val bytes = ByteArray(length)
        DataInputStream(s.inputStream).readFully(bytes)
        return JSONObject(String(bytes, Charsets.UTF_8))
    }

    private fun view(run: () -> Unit): Response {
        run()
        return view()
    }

    private fun view(waiting: Boolean = false): Response {
        val pending = control.pending
        val notice = control.notice
        val out = JSONObject()
            .put("available", true)
            .put("panel", false)
            .put("job", cooker.job?.json() ?: JSONObject.NULL)
            .put(
                "pending",
                pending?.let {
                    JSONObject()
                        .put("action", it.action)
                        .put("job", it.job?.json() ?: JSONObject.NULL)
                        .put("change", it.change?.json() ?: JSONObject.NULL)
                        .put("source", it.source)
                        .put("expires_at", Instant.ofEpochMilli(it.expiresAt).toString())
                } ?: JSONObject.NULL,
            )
            .put(
                "message",
                notice?.let {
                    JSONObject()
                        .put("id", it.id)
                        .put("title", it.title ?: JSONObject.NULL)
                        .put("text", it.text)
                        .put("expires_at", Instant.ofEpochMilli(it.expiresAt).toString())
                } ?: JSONObject.NULL,
            )
        return json(out, if (waiting) Response.Status.ACCEPTED else Response.Status.OK)
    }

    /** The scale log from RAM, for looking back after a restart of the MCU. */
    private fun scaleJson() = JSONObject()
        .put("zero_g", cooker.zeroG)
        .put("empty_g", cooker.emptyG ?: JSONObject.NULL)
        .put("log", JSONArray(cooker.scaleLog().map {
            JSONObject().put("at_ms", it.atMs).put("raw_g", it.rawG).put("plate_g", it.plateG).put("note", it.note ?: JSONObject.NULL)
        }))

    private fun json(body: JSONObject, status: Response.Status = Response.Status.OK) =
        newFixedLengthResponse(status, "application/json", body.toString())

    private fun error(status: Response.Status, detail: String?) = json(JSONObject().put("detail", detail ?: "Fehler"), status)

    companion object {
        private const val MAX_BODY = 4096
        private val LABELS = mapOf(
            Code.STANDBY to "Standby",
            Code.COOKING to "Cooking",
            Code.KEEP_WARM to "Cooking",
            Code.PAUSED to "Paused",
            Code.ERROR to "Error",
            Code.LOCKING to "Locking",
            Code.TURBO to "Turbo",
            Code.FINISHED to "Complete",
        )

        // Strict on types: this is what the network sends.
        private fun JSONObject.int(key: String): Int? = if (isNull(key)) null else get(key) as? Int ?: throw JSONException(key)
        private fun JSONObject.text(key: String): String? = if (isNull(key)) null else get(key) as? String ?: throw JSONException(key)
        private fun JSONObject.flag(key: String): Boolean? = if (isNull(key)) null else get(key) as? Boolean ?: throw JSONException(key)

        fun job(b: JSONObject) = Job(
            mode = b.text("mode") ?: "manual",
            durationS = b.int("duration_s") ?: throw JSONException("duration_s"),
            tempC = b.int("temp_c"),
            speedLevel = b.int("speed_level"),
            reverse = b.flag("reverse") ?: false,
            name = b.text("name"),
        )

        fun change(b: JSONObject) = Change(b.int("duration_s"), b.int("temp_c"), b.int("speed_level"), b.flag("reverse"))

        fun Job.json(): JSONObject = JSONObject()
            .put("mode", if (mode in INSERT_MAX_SPEED || mode == "clean") "manual" else mode) // the core knows only its own three
            .put("duration_s", durationS)
            .put("temp_c", tempC ?: JSONObject.NULL)
            .put("speed_level", speedLevel ?: JSONObject.NULL)
            .put("reverse", reverse)
            .put("name", name ?: JSONObject.NULL)

        private fun Change.json(): JSONObject = JSONObject()
            .put("duration_s", durationS ?: JSONObject.NULL)
            .put("temp_c", tempC ?: JSONObject.NULL)
            .put("speed_level", speedLevel ?: JSONObject.NULL)
            .put("reverse", reverse ?: JSONObject.NULL)

        /** The core's `CookerState`, so its history, its cook mode and Home Assistant read it unchanged. */
        fun stateJson(s: CookerState): JSONObject {
            val out = JSONObject().put("reachable", s.reachable).put("updated_at", Instant.now().toString())
            if (!s.reachable) return out
            val job = s.job
            return out
                .put("status", if (s.status == Code.KEEP_WARM) Code.COOKING else s.status)
                .put("status_label", LABELS[s.status] ?: "Unknown")
                .put("remaining_s", s.remainingS ?: JSONObject.NULL)
                .put("fault", if (s.fault != 0) s.fault else JSONObject.NULL)
                .put("cook_type", if (job != null) 0 else JSONObject.NULL)
                .put("cook_name", if (job != null) job.name ?: "Manuell" else JSONObject.NULL)
                .put(
                    "raw",
                    JSONObject()
                        .put("weight_g", s.weightG)
                        .put("temp_c", s.tempC)
                        .put("motor_rpm", s.motorRpm)
                        .put("motor_dir", s.motorDir)
                        .put("heating", s.heating)
                        .put("elapsed_s", s.elapsedS)
                        .put("job", job?.json() ?: JSONObject.NULL),
                )
        }
    }
}
