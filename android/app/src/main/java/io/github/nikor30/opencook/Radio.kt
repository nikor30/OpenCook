package io.github.nikor30.opencook

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class Station(val name: String, val url: String)

// shortcut: a fixed list, checked 2026-12-16; when the household wants its own stations, serve them from the core.
val STATIONS = listOf(
    Station("Deutschlandfunk", "https://st01.sslstream.dlf.de/dlf/01/128/mp3/stream.mp3"),
    Station("DLF Kultur", "https://st02.sslstream.dlf.de/dlf/02/128/mp3/stream.mp3"),
    Station("hr1", "https://dispatcher.rndfnk.com/hr/hr1/live/mp3/high"),
    Station("hr3", "https://dispatcher.rndfnk.com/hr/hr3/live/mp3/high"),
    Station("FFH", "https://mp3.ffh.de/radioffh/hqlivestream.mp3"),
    Station("SWR3", "https://liveradio.swr.de/sw282p3/swr3/play.mp3"),
    Station("1LIVE", "https://wdr-1live-live.icecastssl.wdr.de/wdr/1live/live/mp3/128/stream.mp3"),
    Station("Bayern 3", "https://dispatcher.rndfnk.com/br/br3/live/mp3/mid"),
    Station("radioeins", "https://dispatcher.rndfnk.com/rbb/radioeins/live/mp3/mid"),
    Station("Antenne Bayern", "https://stream.antenne.de/antenne"),
    Station("Radio Bob", "https://streams.radiobob.de/bob-national/mp3-192/streams.radiobob.de/"),
    Station("Klassik Radio", "https://stream.klassikradio.de/live/mp3-192/stream.klassikradio.de/"),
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

    fun play(next: Station) {
        station = next
        connect()
    }

    fun stop() {
        station = null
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
            runCatching { setDataSource("http://127.0.0.1:${App.PORT}/radio/${STATIONS.indexOf(want)}"); prepareAsync() }.onFailure { retry(want) }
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
