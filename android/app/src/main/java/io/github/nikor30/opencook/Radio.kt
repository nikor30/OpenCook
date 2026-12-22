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
/** How long a station waits for the speaker to wake before the cooker plays it itself. */
private const val WAKE_MS = 15_000L
/** How long the hi-fi has to dial in after its Bluetooth connection is up; it takes half a second. */
private const val DIAL_MS = 20_000L
private const val ACTIVE_CHANGED = "android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED" // hidden in the SDK

/** Internet radio through the paired speaker or the cooker's own. It keeps playing while the screen rests. */
class Radio(private val context: Context, private val sony: Sony) {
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
    private var lastName by mutableStateOf(prefs.getString("last_station", null))
    /** The station that played last: what "on" means when nobody names one. */
    val last get() = stations.firstOrNull { it.name == lastName } ?: stations.firstOrNull()
    /** When the radio was last switched on; that counts as someone wanting to listen. */
    var since = 0L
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
        }, IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).apply { addAction(ACTIVE_CHANGED) })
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
    /** Where the radio should sound: [BLUETOOTH] is the paired speaker, woken for it; [LOCAL] the cooker's own. */
    var output by mutableStateOf(prefs.getString("output", null)?.takeIf { it in OUTPUTS } ?: BLUETOOTH)
        private set
    /** A station waits for the speaker to wake up and take the sound. */
    var waking by mutableStateOf(false)
        private set
    /** The speaker is connected, whether it plays the sound or not. */
    private var connected = false
    /** Bluetooth restarts so that the hi-fi dials in again. */
    var relinking by mutableStateOf(false)
        private set
    private var relinked = false // done once by itself, so a speaker that never dials in is left in peace
    private val wakeOver = Runnable { if (waking) { waking = false; connect() } } // it did not come: the cooker plays

    private fun sink(): BluetoothDevice? = bluetooth?.bondedDevices.orEmpty()
        .sortedBy { if (it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO) 0 else 1 }.firstOrNull()

    // shortcut: connect, setActiveDevice and getActiveDevice are hidden API (open to apps with BLUETOOTH_ADMIN on Android 10); newer Android closes them.
    private fun hidden(name: String, vararg device: BluetoothDevice?): Any? {
        val proxy = a2dp ?: return null
        val types = Array(device.size) { BluetoothDevice::class.java }
        return runCatching { proxy.javaClass.getMethod(name, *types).invoke(proxy, *device) }.onFailure { Log.w("Radio", "$name: $it") }.getOrNull()
    }

    private fun look() {
        val device = sink()
        speaker = device?.name?.substringBefore(':')?.lowercase()?.replaceFirstChar { it.uppercase() }
        connected = device != null && a2dp?.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED
        onSpeaker = connected && hidden("getActiveDevice") == device
        // A speaker that connects takes all sound by itself; set to the cooker's own, it only stays in reach.
        if (connected && onSpeaker != (output == BLUETOOTH)) route()
        if (connected && !relinked) main.postDelayed({ if (connected && !relinked && !sony.linked) relink() }, DIAL_MS)
        if (waking && onSpeaker && bluetooth?.isEnabled == true) {
            waking = false
            main.removeCallbacks(wakeOver)
            connect()
        }
        // Android keeps one level per output and switches a moment after the speaker comes or goes
        main.postDelayed({ volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat() }, 2000)
    }

    /** Asks the paired speaker to connect; one in Bluetooth standby switches itself on. */
    fun toSpeaker() {
        hidden("connect", sink() ?: return)
    }

    /** Gets the hi-fi to take commands: wakes it, or when it is connected already lets it dial in again. */
    fun reach() = if (connected) relink() else toSpeaker()

    /**
     * The hi-fi dials in only right after Bluetooth connects. After a restart of the cooker it is often
     * connected before the app listens, and stays deaf until the next connection: so make one.
     */
    private fun relink() {
        val bt = bluetooth ?: return
        if (relinking || sony.linked) return
        Log.i("Radio", "the hi-fi has not dialled in: restarting Bluetooth")
        relinking = true
        relinked = true
        if (station != null && onSpeaker) { // silent meanwhile, look() starts it again on the speaker
            release()
            waking = true
            main.postDelayed(wakeOver, 2 * DIAL_MS)
        }
        bt.disable()
        main.postDelayed({ bt.enable() }, 6_000)
        main.postDelayed({ if (!connected) toSpeaker() }, DIAL_MS)
        main.postDelayed({ relinking = false }, 2 * DIAL_MS)
    }

    /** Sends the sound where [output] says. The speaker stays connected either way, so it still takes commands. */
    private fun route() {
        val device = sink() ?: return
        if (a2dp?.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED) hidden("setActiveDevice", device.takeIf { output == BLUETOOTH })
        else if (output == BLUETOOTH && station != null) hidden("connect", device)
    }

    fun outputTo(which: String) {
        if (which !in OUTPUTS || which == output) return
        output = which
        prefs.edit().putString("output", which).apply()
        route()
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
            val logo = runCatching { picture(bytes, 384) }.getOrNull() ?: continue // large: it stands in for the cover
            main.post { logos[station.name] = logo }
        }
    }

    // ---------- the hi-fi's own stations ----------

    private val asked = HashSet<String>()

    /** Logos for the hi-fi's stations, by the names it shows; each is looked up once and kept like the others. */
    fun wantLogos(names: Collection<String>) {
        val missing = names.filter { it !in logos && asked.add(it) }
        if (missing.isNotEmpty()) pictures.execute { missing.forEach { name -> runCatching { findLogo(name) }.onFailure { Log.w("Radio", "logo $name: $it") } } }
    }

    // shortcut: the open directory's pictures are not all logos and a few are wrong; to correct one, add the station to the internet radio list under the same name.
    private fun findLogo(name: String) {
        val dir = File(context.filesDir, "logos").apply { mkdirs() }
        fun file(of: String) = File(dir, of.replace(Regex("[^A-Za-z0-9]"), "_"))
        val own = stations.firstOrNull { plain(it.name) == plain(name) }?.let { file(it.name) }?.takeIf { it.exists() }
        val kept = own ?: file("hifi $name")
        if (kept.exists()) {
            val logo = picture(kept.readBytes(), 192)
            main.post { logos[name] = logo }
            return
        }
        for (query in logoQueries(name)) {
            val found = JSONArray(String(fetch("https://de1.api.radio-browser.info/json/stations/search?name=${URLEncoder.encode(query, "UTF-8")}&countrycode=DE&hidebroken=true&order=clickcount&reverse=true&limit=40")))
            val pictures = rankLogos(query, (0 until found.length()).map { found.getJSONObject(it).run { optString("name") to optString("favicon") } })
            for (url in pictures.take(3)) {
                val bytes = runCatching { fetch(url) }.getOrNull() ?: continue
                val logo = runCatching { picture(bytes, 192) }.getOrNull() ?: continue
                kept.writeBytes(bytes)
                main.post { logos[name] = logo }
                return
            }
            if (pictures.isNotEmpty()) return
        }
    }

    /** What the hi-fi's FM places are called: it lists them by frequency only and names a station once it plays. */
    val fmNames = mutableStateMapOf<String, String>().apply {
        runCatching { JSONObject(prefs.getString("fm_names", "{}")!!).let { saved -> saved.keys().forEach { put(it, saved.getString(it)) } } }
    }

    fun learn(frequency: String, name: String) {
        if (fmNames[frequency] == name) return
        fmNames[frequency] = name
        prefs.edit().putString("fm_names", JSONObject(fmNames.toMap()).toString()).apply()
    }

    fun play(next: Station) {
        val cold = station == null || waking // a running station changes at once, wherever it sounds
        hifi?.let {
            if (!it.onBluetooth) it.bluetooth() // the hi-fi was on one of its own sources
            handOver(it, true) // now, not at the first touch of the volume: that step would come out louder
        }
        station = next
        title = null
        cover = null
        since = System.currentTimeMillis()
        lastName = next.name
        prefs.edit().putString("last_station", next.name).apply()
        main.removeCallbacks(wakeOver)
        if (output == BLUETOOTH && !onSpeaker) route()
        waking = cold && output == BLUETOOTH && speaker != null && !onSpeaker
        if (!waking) return connect()
        main.postDelayed(wakeOver, WAKE_MS) // the station starts when the speaker has the sound, see look()
    }

    /** On with the station that played last. */
    fun resume() {
        if (station == null) last?.let(::play)
    }

    /** [by] stations on in the list, around the end; from off: the last one. */
    fun skip(by: Int) {
        val at = stations.indexOf(station ?: return resume())
        play(stations[Math.floorMod(at + by, stations.size)])
    }

    fun stop() {
        station = null
        title = null
        cover = null
        waking = false
        main.removeCallbacks(wakeOver)
        release()
    }

    /** While the hi-fi plays and takes commands, its volume is the one that counts. */
    private val hifi get() = sony.takeIf { it.linked && onSpeaker }

    /** How loud it is, 0–1: the hi-fi's own volume while it plays, else the cooker's. */
    val level get() = hifi?.let { (it.volume ?: 0) / it.volumeMax.toFloat() } ?: volume

    /** [level] in words: the number on the hi-fi's own display, or the cooker's share. */
    val levelText get() = hifi?.volume?.toString() ?: "${Math.round(volume * 100)} %"

    /**
     * Without the control link the cooker did the quieting for a hi-fi left loud. With it the cooker
     * sends at full level and the hi-fi sets the volume, the same for all its sources; before the
     * cooker lets go, the hi-fi comes down to [Sony.QUIET].
     */
    private fun handOver(hifi: Sony, coming: Boolean = hifi.onBluetooth, then: () -> Unit = {}) {
        if (!coming || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == max) return then()
        hifi.volumeTo(minOf(hifi.volume ?: Sony.QUIET, Sony.QUIET)) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0)
            volume = 1f
            then()
        }
    }

    fun volumeStep(delta: Int) {
        val hifi = hifi ?: return volumeTo((audio.getStreamVolume(AudioManager.STREAM_MUSIC) + delta) / max.toFloat())
        handOver(hifi) { hifi.volumeStep(delta) }
    }

    /** [fraction] 0–1 of the loudest; the cooker knows [max] steps. */
    fun volumeTo(fraction: Float) {
        hifi?.let { return handOver(it) { it.volumeTo(Math.round(fraction * it.volumeMax)) } }
        val level = Math.round(fraction * max).coerceIn(0, max)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
        volume = level / max.toFloat()
    }

    /** What the network may know and change, see [Api]. */
    fun json(): JSONObject = JSONObject()
        .put("playing", station != null)
        .put("sounding", sounding)
        .put("station", station?.name ?: JSONObject.NULL)
        .put("title", title ?: JSONObject.NULL)
        .put("volume", Math.round(level * 100) / 100.0)
        .put("stations", JSONArray(stations.map { it.name }))
        .put("speaker", speaker ?: JSONObject.NULL)
        .put("on_speaker", onSpeaker)
        .put("output", output)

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

    companion object {
        const val LOCAL = "local"
        const val BLUETOOTH = "bluetooth"
        val OUTPUTS = listOf(LOCAL, BLUETOOTH)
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

/**
 * How to ask the station directory for the hi-fi's [name]: as it stands (a word with "_" in it had an
 * umlaut the hi-fi cannot show), written together, then without its last words (DAB cuts names at 16 letters).
 */
fun logoQueries(name: String): List<String> {
    val words = name.split(" ").filter { it.isNotBlank() && '_' !in it }
    val shorter = (words.size - 1 downTo 1).map { words.take(it).joinToString(" ") }.filter { plain(it).length >= 5 && plain(it) != "radio" }
    return (listOf(words.joinToString(" ")) + (if (words.size > 1) listOf(words.joinToString("")) else emptyList()) + shorter).filter { it.isNotBlank() }.distinct()
}

/**
 * The pictures of the directory's [stations] (name to picture address) that may be the logo of [query],
 * the likeliest first: the station of exactly that name, a picture from the station's own site, one that
 * is called a logo or an icon, the shortest name (the others are its side channels).
 */
fun rankLogos(query: String, stations: List<Pair<String, String>>): List<String> {
    val key = plain(query)
    val words = key.split(" ").filter { it.length >= 4 && it != "radio" }
    return stations
        .filter { (name, picture) -> picture.startsWith("http") && !picture.substringBefore('?').endsWith(".svg", true) && " $key " in " ${plain(name)} " }
        .sortedWith(
            compareBy(
                { (name, _) -> plain(name).removePrefix("radio ") != key },
                { (_, picture) -> words.none { it in picture.substringAfter("//").substringBefore('/').lowercase() } },
                { (_, picture) -> !Regex("logo|icon", RegexOption.IGNORE_CASE).containsMatchIn(picture.substringAfterLast('/')) },
                { (name, _) -> name.length },
            ),
        )
        .map { it.second }.distinct()
}

/** A station title as a catalogue search: without the joining words stations put between artist and song. */
fun searchTerm(said: String) = said.replace(Regex("\\bvon\\b|\\bfeat\\.?|[\"*–-]"), " ").replace(Regex("\\s+"), " ").trim()

/**
 * A station's title as what is on and by whom: "David Bowie - China Girl" and "\"You Wish\" von Nightmares On Wax"
 * name a song and its artist. Anything else stands as it is, and a station that names itself is no artist.
 */
fun nowPlaying(said: String?, station: String = ""): Pair<String?, String?> {
    if (said == null) return null to null
    val dash = said.split(" - ", limit = 2).takeIf { it.size == 2 }?.let { it[1] to it[0] }
    val by = Regex("^\"(.+?)\\s*\" von (.+)$").find(said)?.destructured?.let { (song, artist) -> song to artist }
    val (song, artist) = dash ?: by ?: return said to null
    return song.trim() to artist.trim().takeIf { plain(it) != plain(station) }
}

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
