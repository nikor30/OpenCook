package io.github.nikor30.opencook

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import io.github.nikor30.opencook.driver.Control
import io.github.nikor30.opencook.driver.Cooker
import io.github.nikor30.opencook.driver.Link
import io.github.nikor30.opencook.ui.Panel
import java.net.NetworkInterface

/** Everything that outlives the screen: the serial engine, the presence rule, the API. */
class App : Application() {
    lateinit var prefs: SharedPreferences
    lateinit var cooker: Cooker
    lateinit var control: Control
    lateinit var hub: Hub
    lateinit var panel: Panel
    lateinit var radio: Radio
    lateinit var sony: Sony
    lateinit var hoto: Hoto
    private var api: Api? = null
    private val main = Handler(Looper.getMainLooper())
    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull() }
    private val alarm by lazy { runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull() }

    val link get() = prefs.getString("link", DEFAULT_LINK)!!
    val core get() = prefs.getString("core", "")!!

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences("opencook", Context.MODE_PRIVATE)
        cooker = Cooker({ Link.open(link) })
        cooker.zeroG = prefs.getInt("zero", 0)
        cooker.onZero = { prefs.edit().putInt("zero", it).apply() }
        if (prefs.contains("pot_g")) cooker.emptyG = prefs.getInt("pot_g", 0) + prefs.getInt("lid_g", 0)
        control = Control(cooker)
        hub = Hub { core }
        sony = Sony({ main.post(it) })
        radio = Radio(this, sony)
        hoto = Hoto(this, prefs)
        panel = Panel(this)
        hoto.onAwake = panel::scaleAwake
        hoto.chime = { attention(ToneGenerator.TONE_PROP_ACK) }
        cooker.onChange = { main.post(panel::sync) }
        cooker.onDry = { stopped, left, fill -> main.post { panel.dry(stopped, left, fill) } }
        control.onChange = { main.post(panel::sync) }
        cooker.start()
        api = Api(PORT, control, radio, sony).also { runCatching { it.start(5000, true) } }
        sony.listen()
        hoto.start()
        startForegroundService(Intent(this, KeepAlive::class.java))
    }

    fun configure(link: String?, core: String?) {
        val edit = prefs.edit()
        if (link != null) edit.putString("link", link.trim().ifEmpty { DEFAULT_LINK })
        if (core != null) edit.putString("core", core.trim())
        edit.apply()
        cooker.reconnect()
    }

    /** Someone should look at the cooker: light the screen and sound a tone ([loud]: as an alarm). */
    fun attention(tone: Int = ToneGenerator.TONE_PROP_BEEP2, ms: Int = 250, loud: Boolean = false) {
        @Suppress("DEPRECATION") // the only way to light the screen from the background on Android 10
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "opencook:attention")
            .acquire(3000)
        (if (loud) alarm else this.tone)?.startTone(tone, ms)
    }

    /** Where the API is reachable, for the settings screen. */
    fun address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.asSequence() }
            .firstOrNull { it.address.size == 4 }
            ?.let { "http://${it.hostAddress}:$PORT" }
    }.getOrNull()

    companion object {
        const val DEFAULT_LINK = "/dev/ttyS2"
        const val PORT = 8080
        const val STOCK_APP = "com.chunmi.multicooker3"
    }
}
