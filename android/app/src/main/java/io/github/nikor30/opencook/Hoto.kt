package io.github.nikor30.opencook

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.xor

/**
 * The kitchen scale next to the cooker (HOTO QWCFC001) over Bluetooth LE, docs/protocol/hoto-scale.md.
 *
 * The scale sleeps most of the time. Its address is handed to the Bluetooth chip, which connects
 * when the scale is switched on; nothing here searches for it (that would need the location right).
 * While someone is [near], the chip listens half of the time instead of 30 ms in every 1.28 s.
 */
class Hoto(private val context: Context, private val prefs: SharedPreferences) {
    /** Logged in: the weight is live. */
    var linked by mutableStateOf(false)
        private set
    /** The unit its knob is set to, see [Weighing.text]; the weight itself always comes in grams. */
    var unit by mutableIntStateOf(0)
        private set
    /** The scale was switched on (true) or is gone (false). */
    var onAwake: (Boolean) -> Unit = {}
    val weighing = Weighing({ prefs.getString(it, null) }, { key, value -> prefs.edit().putString(key, value).apply() }, ::zero) { chime() }
    var chime: () -> Unit = {}
    /** Why it does not work although the scale is there. */
    var problem by mutableStateOf<String?>(null)
        private set
    var known by mutableStateOf(false)
        private set

    /** Someone is in the kitchen: connect quickly. Otherwise the waiting costs the radio next to nothing. */
    var near = false
        set(value) {
            if (field == value) return
            field = value
            if (value && line?.up != true) open() // the other way round, the attempt that runs ends by itself
        }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "hoto").apply { isDaemon = true } }
    private var line: Line? = null // only touched on the main thread
    private val retry = Runnable(::open)

    fun start() {
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0)) {
                BluetoothAdapter.STATE_ON -> open()
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> close()
                else -> Unit
            }
        }, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        open()
    }

    /** The scale's address and its 12-byte Xiaomi token (24 hex digits); a new pairing in Mi Home changes the token. */
    fun configure(mac: String, token: String) {
        val address = mac.uppercase()
        if (!BluetoothAdapter.checkBluetoothAddress(address) || !TOKEN.matches(token)) return
        prefs.edit().putString("hoto_mac", address).putString("hoto_token", token).apply()
        open()
    }

    /** Weigh from here: the scale's own zero button. */
    private fun zero() = tell(HOTO_ZERO)

    /** Asks for the unit, as Xiaomi's own app does every few seconds; meant to keep the scale awake. */
    fun ping() = tell(HOTO_ASK)

    private fun tell(what: ByteArray) {
        val line = line ?: return
        worker.execute { runCatching { line.tell(what) }.onFailure { Log.i("Hoto", "tell: $it") } }
    }

    /** For looking at the page without a scale: am start … --ei hoto_show 5234; the real scale takes over again. */
    fun pretend(tenths: Int) {
        linked = true
        weighing.reading(tenths, true, System.currentTimeMillis())
    }

    private fun open() {
        close()
        val mac = prefs.getString("hoto_mac", null) ?: return
        val token = prefs.getString("hoto_token", null) ?: return
        known = true
        val adapter = BluetoothAdapter.getDefaultAdapter()?.takeIf { it.isEnabled } ?: return
        val line = Line(token.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        this.line = line
        line.gatt = adapter.getRemoteDevice(mac).connectGatt(context, !near, line, BluetoothDevice.TRANSPORT_LE)
        if (line.gatt == null) lost(line, RETRY_MS)
    }

    private fun close() {
        main.removeCallbacks(retry)
        line?.gatt?.close()
        line = null
        linked = false
        weighing.lost(System.currentTimeMillis())
    }

    private fun lost(from: Line, again: Long) {
        if (from !== line) return
        close()
        if (from.up) onAwake(false) // a quick attempt gives up after 30 s; then nothing was there to go
        main.postDelayed(retry, again)
    }

    /** One connection, from the scale waking up to it falling asleep. */
    private inner class Line(private val token: ByteArray) : BluetoothGattCallback() {
        @Volatile var gatt: BluetoothGatt? = null
        var up = false // the scale was reached; only touched on the main thread
        private val said = LinkedBlockingQueue<ByteArray>()
        private val done = LinkedBlockingQueue<Int>() // Bluetooth takes one thing at a time and reports each
        @Volatile private var session: HotoSession? = null
        private var sent = 0

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, state: Int) {
            Log.i("Hoto", "connection $state, status $status")
            this.gatt = gatt
            if (state == BluetoothProfile.STATE_CONNECTED) {
                gatt.discoverServices()
                main.post {
                    if (line !== this) return@post
                    up = true
                    if (problem == null) onAwake(true)
                } // before the login: that takes seconds
            }
            if (state == BluetoothProfile.STATE_DISCONNECTED) main.post { lost(this, 1000) }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = worker.execute {
            try {
                listOf(CONTROL, KEYS).forEach(::subscribe)
                session = hotoLogin(token, ByteArray(16).also(SecureRandom()::nextBytes), ::write) {
                    said.poll(5, TimeUnit.SECONDS) ?: throw IOException("the scale does not answer")
                }
                subscribe(WEIGHT)
                Log.i("Hoto", "logged in")
                main.post { if (line === this) { linked = true; problem = null } }
            } catch (e: Exception) {
                Log.w("Hoto", "login: $e")
                val refused = e is HotoRefused
                main.post {
                    if (line === this) problem = if (refused) "Die Waage lehnt die Anmeldung ab – der Schlüssel passt nicht mehr" else "Die Waage antwortet nicht richtig"
                    lost(this, if (refused) REFUSED_MS else RETRY_MS)
                }
            }
        }

        @Deprecated("the new one starts with Android 13")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, from: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") val data = from.value ?: return
            if (from.uuid != WEIGHT) return Unit.also { said.put(data); Log.v("Hoto", "login: ${data.size} bytes") }
            val plain = session?.open(data) ?: return
            val weight = hotoWeight(plain)
            if (weight == null) Log.v("Hoto", "< " + plain.joinToString(" ") { "%02x".format(it) })
            main.post {
                if (line !== this) return@post
                if (weight != null) weighing.reading(weight.tenths, weight.stable, System.currentTimeMillis())
                else if (plain.size > 6 && plain[3].toInt() == 4) unit = plain[5].toInt()
                else if (plain.size > 5 && plain[3].toInt() == 5) weighing.zeroed()
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = done.put(status)
        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) = done.put(status)

        private fun find(id: UUID) = gatt?.services?.firstNotNullOfOrNull { it.getCharacteristic(id) } ?: throw IOException("the scale has no $id")

        private fun finish(started: Boolean) {
            if (!started || done.poll(5, TimeUnit.SECONDS) != BluetoothGatt.GATT_SUCCESS) throw IOException("Bluetooth did not deliver")
        }

        @Suppress("DEPRECATION")
        private fun subscribe(id: UUID) {
            val from = find(id)
            val gatt = gatt!!
            gatt.setCharacteristicNotification(from, true)
            val switch = from.getDescriptor(NOTIFY) ?: throw IOException("$id cannot notify")
            switch.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            done.clear()
            finish(gatt.writeDescriptor(switch))
        }

        @Suppress("DEPRECATION")
        private fun write(id: UUID, data: ByteArray) {
            val to = find(id)
            to.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            to.value = data
            done.clear()
            finish(gatt!!.writeCharacteristic(to))
        }

        fun tell(what: ByteArray) {
            write(COMMAND, (session ?: return).seal(sent++, what))
        }
    }

    companion object {
        private val TOKEN = Regex("[0-9a-fA-F]{24}")
        private const val RETRY_MS = 10_000L
        private const val REFUSED_MS = 60_000L
        private fun short(id: String) = UUID.fromString("0000$id-0000-1000-8000-00805f9b34fb")
        val CONTROL: UUID = short("0010")
        val KEYS: UUID = short("0019")
        private val NOTIFY = short("2902")
        private val COMMAND = UUID.fromString("00000101-0065-6c62-2e74-6f696d2e696d") // "mi.miot.ble"
        private val WEIGHT = UUID.fromString("00000102-0065-6c62-2e74-6f696d2e696d")
    }
}

/** The scale does not accept the token (or does not know it itself). */
class HotoRefused(why: String) : IOException(why)

class HotoWeight(val tenths: Int, val stable: Boolean)

private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

val HOTO_ZERO = bytes(0x55, 0xaa, 0x00, 0x05, 0x01, 0x00, 0x05, 0xfe)
val HOTO_ASK = bytes(0x55, 0xaa, 0x00, 0x04, 0x01, 0x00, 0x04, 0xfe)

/** Reads `55 aa 01 (07 moving | 08 settled) 03 <tenths of a gram, LE> <flags> <sum> fe`; null for every other message. */
fun hotoWeight(m: ByteArray): HotoWeight? {
    fun at(i: Int) = m[i].toInt() and 0xff
    if (m.size != 10 || at(0) != 0x55 || at(1) != 0xaa || at(2) != 1 || at(3) !in 7..8 || at(4) != 3 || at(9) != 0xfe) return null
    if ((0..7).sumOf(::at) and 0xff != at(8)) return null
    val tenths = at(5) or (at(6) shl 8)
    return HotoWeight(if (at(7) and 0x10 != 0) -tenths else tenths, at(3) == 8)
}

private fun hmac(key: ByteArray, vararg data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
    init(SecretKeySpec(key, algorithm))
    data.forEach(::update)
    doFinal()
}

/**
 * Xiaomi's login to a scale that is already bound to an account. Both sides prove they know the
 * token; it never travels itself and nothing on the scale changes.
 */
fun hotoLogin(token: ByteArray, mine: ByteArray, write: (UUID, ByteArray) -> Unit, next: () -> ByteArray): HotoSession {
    val ready = bytes(0, 0, 1, 1)
    val ok = bytes(0, 0, 1, 0)
    val refused = bytes(0x23, 0, 0, 0)

    fun listen() = next().also { if (it.contentEquals(refused)) throw HotoRefused("the scale refused the login") }
    fun expect(what: ByteArray) { while (!listen().contentEquals(what)) Unit }
    fun send(kind: Int, data: ByteArray) {
        val parts = data.toList().chunked(18) // what fits into one Bluetooth packet
        write(Hoto.KEYS, bytes(0, 0, 0, kind, parts.size, 0))
        expect(ready)
        parts.forEachIndexed { i, part -> write(Hoto.KEYS, bytes(i + 1, 0) + part) }
        expect(ok)
    }
    fun receive(): ByteArray {
        var head = listen()
        while (head.size < 6 || head[0].toInt() != 0 || head[1].toInt() != 0) head = listen()
        val count = head[4].toInt() and 0xff
        write(Hoto.KEYS, ready)
        var data = ByteArray(0)
        for (i in 1..count) {
            val part = listen()
            if (part.size < 2 || part[0].toInt() != i || part[1].toInt() != 0) throw IOException("a part of the scale's answer is missing")
            data += part.copyOfRange(2, part.size)
        }
        write(Hoto.KEYS, ok)
        return data
    }

    write(Hoto.CONTROL, bytes(0x24, 0, 0, 0))
    send(0x0b, mine)
    val its = receive()
    val secret = hmac(mine + its, token) // HKDF-SHA256
    val first = hmac(secret, "mible-login-info".toByteArray(), bytes(1))
    val session = HotoSession(first + hmac(secret, first, "mible-login-info".toByteArray(), bytes(2)))
    if (!MessageDigest.isEqual(receive(), hmac(session.itsKey, its, mine))) throw HotoRefused("the token does not match")
    send(0x0a, hmac(session.myKey, mine, its))
    expect(bytes(0x21, 0, 0, 0))
    return session
}

/** The keys of one connection; messages are AES-CCM with a 4-byte tag behind a 2-byte counter. */
class HotoSession(keys: ByteArray) {
    val itsKey = keys.copyOfRange(0, 16)
    val myKey = keys.copyOfRange(16, 32)
    private val itsStart = keys.copyOfRange(32, 36)
    private val myStart = keys.copyOfRange(36, 40)

    /** A message from the scale; null when it is not genuine. */
    fun open(packet: ByteArray): ByteArray? {
        if (packet.size < 6) return null
        val count = packet.copyOfRange(0, 2)
        val (plain, tag) = ccm(itsKey, itsStart, count, packet.copyOfRange(2, packet.size - 4), false)
        return plain.takeIf { MessageDigest.isEqual(tag, packet.copyOfRange(packet.size - 4, packet.size)) }
    }

    fun seal(number: Int, plain: ByteArray): ByteArray {
        val count = bytes(number, number shr 8)
        val (data, tag) = ccm(myKey, myStart, count, plain, true)
        return count + data + tag
    }

    // By hand, because Android 10's own security provider has no CCM. One block cipher, at most 255 bytes.
    private fun ccm(key: ByteArray, start: ByteArray, count: ByteArray, data: ByteArray, sealing: Boolean): Pair<ByteArray, ByteArray> {
        val aes = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        val nonce = start + ByteArray(4) + count + ByteArray(2)
        fun stream(block: Int) = aes.doFinal(bytes(2) + nonce + bytes(0, 0, block))
        val other = ByteArray(data.size) { data[it] xor stream(1 + it / 16)[it % 16] }
        val plain = if (sealing) data else other
        var mac = aes.doFinal(bytes(0x0a) + nonce + bytes(0, 0, plain.size))
        for (from in plain.indices step 16) {
            mac = aes.doFinal(ByteArray(16) { mac[it] xor (plain.getOrNull(from + it) ?: 0) })
        }
        val mask = stream(0)
        return other to ByteArray(4) { mac[it] xor mask[it] }
    }
}
