package io.github.nikor30.opencook

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.concurrent.Executors

class Station(val name: String, val url: String, val art: String)

// The stations a new cooker starts with, checked 2026-12-16; the household changes them in the settings.
// The logos stay on the stations' servers; the cooker fetches each once and keeps it (not in the repo: trademarks).
val STATIONS = listOf(
    Station("Radio Zlín", "https://ice.radia.cz/radiozlin128.mp3", "https://hitradiozlin.cz/design/favicons/ms-icon-310x310.png"),
    Station("Frekvence 1", "https://playerservices.streamtheworld.com/api/livestream-redirect/FREKVENCE1.mp3", "https://www.frekvence1.cz/img/favicons/apple-touch-icon.png"),
    Station("hr3", "https://dispatcher.rndfnk.com/hr/hr3/live/mp3/high", "https://www.hr3.de/favicon.png"),
    Station("FFH", "https://mp3.ffh.de/radioffh/hqlivestream.mp3", "https://www.ffh.de/android-icon.png"),
    Station("SWR3", "https://liveradio.swr.de/sw282p3/swr3/play.mp3", "https://swr3.de/assets/swr3/icons/apple-touch-icon.png"),
    Station("1LIVE", "https://wdr-1live-live.icecastssl.wdr.de/wdr/1live/live/mp3/128/stream.mp3", "https://www1.wdr.de/radio/1live/resources/img/favicon/apple-touch-icon.png"),
    Station("Bayern 3", "https://dispatcher.rndfnk.com/br/br3/live/mp3/mid", "https://api.ardmediathek.de/image-service/images/urn:ard:image:52fd25fc45de7c6a?w=256"),
    Station("radioeins", "https://dispatcher.rndfnk.com/rbb/radioeins/live/mp3/mid", "https://www.radioeins.de/content/dam/rbb/rbb/logos/touch/rad-128.png"),
    Station("Antenne Bayern", "https://stream.antenne.de/antenne", "https://www.antenne.de/logos/station-antenne-bayern/apple-touch-icon.png"),
    Station("Radio Bob", "https://streams.radiobob.de/bob-national/mp3-192/streams.radiobob.de/", "https://upload.radiobob.de/production/static/1796906073142/icons/icon_512.8WpccMNcjjc.png"),
    Station("Klassik Radio", "https://stream.klassikradio.de/live/mp3-192/stream.klassikradio.de/", "https://klassikradio.de/img/ms-mediumtile.png"),
)

private const val RETRY_MS = 5_000L

/** Internet radio through the cooker's speaker. It keeps playing while the screen rests. */
class Radio(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    private var player: MediaPlayer? = null

    /** The station that should play; null: off. */
    var station by mutableStateOf<Station?>(null)
        private set
    /** Sound is coming out (false while it connects or reconnects). */
    var sounding by mutableStateOf(false)
        private set
    var volume by mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat())
        private set
    /** What the station says is on, e.g. "David Bowie - China Girl"; null: nothing said yet. */
    var title by mutableStateOf<String?>(null)
        private set
    /** The album cover of [title], when the song could be found for sure. */
    var cover by mutableStateOf<ImageBitmap?>(null)
        private set
    val logos = mutableStateMapOf<String, ImageBitmap>()
    private val pictures = Executors.newSingleThreadExecutor()
    private val prefs = context.getSharedPreferences("opencook", Context.MODE_PRIVATE)

    /** The household's stations; read by the stream relay on its own thread, so always a whole new list. */
    var stations by mutableStateOf(loadStations())
        private set

    init {
        pictures.execute(::loadLogos)
        bluetooth?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                a2dp = proxy
                look()
            }

            override fun onServiceDisconnected(profile: Int) {
                a2dp = null
            }
        }, BluetoothProfile.A2DP)
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = look()
        }, IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED))
    }

    // ---------- the speaker over Bluetooth ----------

    private val bluetooth: BluetoothAdapter? get() = BluetoothAdapter.getDefaultAdapter()
    private var a2dp: BluetoothProfile? = null
    /** The paired speaker's name, e.g. "Sony"; null when none is paired. */
    var speaker by mutableStateOf<String?>(null)
        private set
    /** The sound goes to that speaker now. */
    var onSpeaker by mutableStateOf(false)
        private set

    private fun sink(): BluetoothDevice? = bluetooth?.bondedDevices.orEmpty()
        .sortedBy { if (it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO) 0 else 1 }.firstOrNull()

    private fun look() {
        val device = sink()
        speaker = device?.name?.substringBefore(':')?.lowercase()?.replaceFirstChar { it.uppercase() }
        onSpeaker = device != null && a2dp?.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED
    }

    /** Asks the paired speaker to take the sound; one in Bluetooth standby switches itself on. */
    fun toSpeaker() {
        val device = sink() ?: return
        val proxy = a2dp ?: return
        // shortcut: BluetoothA2dp.connect is hidden API (open to apps on Android 10, needs BLUETOOTH_ADMIN); newer Android closes it.
        runCatching { proxy.javaClass.getMethod("connect", BluetoothDevice::class.java).invoke(proxy, device) }
            .onFailure { Log.w("Radio", "speaker: $it") }
    }

    private fun loadStations(): List<Station> {
        val saved = prefs.getString("stations", null) ?: return STATIONS
        return runCatching {
            val list = JSONArray(saved)
            (0 until list.length()).map { list.getJSONObject(it).run { Station(getString("name"), getString("url"), optString("art")) } }
        }.getOrDefault(STATIONS)
    }

    private fun keep(list: List<Station>) {
        stations = list
        val out = JSONArray()
        list.forEach { out.put(JSONObject().put("name", it.name).put("url", it.url).put("art", it.art)) }
        prefs.edit().putString("stations", out.toString()).apply()
        pictures.execute(::loadLogos)
    }

    fun add(station: Station) {
        if (stations.none { it.url == station.url }) keep(stations + station)
    }

    fun remove(gone: Station) {
        if (station === gone) stop()
        keep(stations - gone)
    }

    /** One place up or down in the list. */
    fun move(it: Station, by: Int) {
        val at = stations.indexOf(it)
        val to = (at + by).coerceIn(0, stations.lastIndex)
        if (at < 0 || at == to) return
        keep(stations.toMutableList().apply { add(to, removeAt(at)) })
    }

    fun reset() {
        stop()
        keep(STATIONS)
    }

    /** Stations by name from the open radio-browser.info directory: only plain streams this player can take. */
    fun search(name: String): List<Station> {
        val query = URLEncoder.encode(name.trim(), "UTF-8")
        val list = JSONArray(String(fetch("https://de1.api.radio-browser.info/json/stations/byname/$query?limit=40&hidebroken=true&order=clickcount&reverse=true")))
        return (0 until list.length()).map { list.getJSONObject(it) }
            .filter { it.optInt("hls") == 0 && it.optString("codec").uppercase() in setOf("MP3", "AAC", "AAC+") }
            .map { Station(it.optString("name").trim(), it.optString("url_resolved").ifEmpty { it.optString("url") }, it.optString("favicon")) }
            .filter { it.url.startsWith("http") }
            .distinctBy { it.url }
            .take(12)
    }

    /** The stream relay heard a new title; called on its thread. */
    fun heard(raw: String) {
        val said = raw.trim(' ', '*').ifEmpty { return }
        main.post {
            if (said == title) return@post
            title = said
            cover = null
            pictures.execute {
                val found = runCatching { findCover(said) }.onFailure { Log.w("Radio", "cover: $it") }.getOrNull()
                if (found != null) main.post { if (title == said) cover = found }
            }
        }
    }

    private fun findCover(said: String): ImageBitmap? {
        val term = URLEncoder.encode(searchTerm(said), "UTF-8")
        val results = JSONObject(String(fetch("https://itunes.apple.com/search?term=$term&entity=song&limit=5&country=DE"))).getJSONArray("results")
        for (i in 0 until results.length()) {
            val song = results.getJSONObject(i)
            if (!sameSong(said, song.optString("artistName"), song.optString("trackName"))) continue
            val art = song.optString("artworkUrl100").ifEmpty { return null }
            return picture(fetch(art.replace("100x100bb", "600x600bb")), 600)
        }
        return null
    }

    // shortcut: a logo is fetched once and kept for good; to refresh one, clear the app's data.
    private fun loadLogos() {
        val dir = File(context.filesDir, "logos").apply { mkdirs() }
        for (station in stations) {
            if (station.name in logos || station.art.isBlank()) continue
            val file = File(dir, station.name.replace(Regex("[^A-Za-z0-9]"), "_"))
            val bytes = runCatching { if (file.exists()) file.readBytes() else fetch(station.art).also(file::writeBytes) }
                .onFailure { Log.w("Radio", "logo ${station.name}: $it") }.getOrNull() ?: continue
            val logo = runCatching { picture(bytes, 192) }.getOrNull() ?: continue
            main.post { logos[station.name] = logo }
        }
    }

    fun play(next: Station) {
        station = next
        title = null
        cover = null
        connect()
    }

    fun stop() {
        station = null
        title = null
        cover = null
        release()
    }

    fun volumeStep(delta: Int) {
        val level = (audio.getStreamVolume(AudioManager.STREAM_MUSIC) + delta).coerceIn(0, max)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
        volume = level / max.toFloat()
    }

    private fun connect() {
        release()
        val want = station ?: return
        player = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
            setOnPreparedListener { if (station === want) { it.start(); sounding = true } }
            // A live stream that ends or fails has lost the network: try again while the station is still wanted.
            setOnErrorListener { _, what, extra -> Log.w("Radio", "${want.name}: error $what/$extra"); retry(want); true }
            setOnCompletionListener { retry(want) }
            runCatching { setDataSource("http://127.0.0.1:${App.PORT}/radio/${stations.indexOf(want)}"); prepareAsync() }.onFailure { retry(want) }
        }
    }

    private fun retry(want: Station) {
        release()
        main.postDelayed({ if (station === want && player == null) connect() }, RETRY_MS)
    }

    private fun release() {
        sounding = false
        player?.let { runCatching { it.reset() }; it.release() }
        player = null
    }
}

private fun fetch(url: String): ByteArray {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 10_000
    connection.readTimeout = 10_000
    connection.setRequestProperty("User-Agent", "OpenCook")
    connection.inputStream.use { input ->
        val bytes = input.readBytes()
        require(bytes.size <= 4_000_000) { "too large" }
        return bytes
    }
}

/** Decoded no larger than about [px] pixels: a big picture costs memory this cooker does not have. */
private fun picture(bytes: ByteArray, px: Int): ImageBitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, minOf(bounds.outWidth, bounds.outHeight) / px) }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap() ?: error("not a picture")
}

private fun plain(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

/** A station title as a catalogue search: without the joining words stations put between artist and song. */
fun searchTerm(said: String) = said.replace(Regex("\\bvon\\b|\\bfeat\\.?|[\"*–-]"), " ").replace(Regex("\\s+"), " ").trim()

/** True when the station's title names this song's (first) artist and its title; talk and news never match. */
fun sameSong(said: String, artist: String, track: String): Boolean {
    val text = plain(said)
    val who = plain(artist.split(" & ", ",").first())
    val what = plain(track.replace(Regex("\\s*[(\\[].*"), ""))
    return who.isNotEmpty() && what.isNotEmpty() && who in text && what in text
}

/**
 * Passes on the audio of a stream with ICY metadata and hands each title in it to [onTitle].
 * Every [every] bytes of audio, the stream carries one length byte and that many 16-byte blocks of text.
 */
class IcyStream(private val input: InputStream, private val every: Int, private val onTitle: (String) -> Unit) : InputStream() {
    private var left = every

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (left == 0) {
            val blocks = input.read()
            if (blocks < 0) return -1
            val meta = ByteArray(blocks * 16)
            DataInputStream(input).readFully(meta)
            Regex("StreamTitle='(.*?)';").find(text(meta))?.groupValues?.get(1)?.let(onTitle)
            left = every
        }
        val n = input.read(b, off, minOf(len, left))
        if (n > 0) left -= n
        return n
    }

    override fun close() = input.close()

    // Most stations send UTF-8, some still Latin-1.
    private fun text(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        String(bytes, Charsets.ISO_8859_1)
    }
}
