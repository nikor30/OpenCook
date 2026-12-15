package io.github.nikor30.opencook.driver

import java.io.Closeable
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The wire to the MCU: one request, one reply. The MCU never talks unasked, and it stays silent
 * for up to ten seconds while it locks the lid; a late reply must not answer the next request.
 */
class Link(private val input: InputStream, private val output: OutputStream, private val closer: Closeable) : Closeable {
    private val received = LinkedBlockingQueue<Int>()

    @Volatile private var ended = false
    private var index = 0

    init {
        // A blocking read cannot time out, so one thread only reads and the caller waits on the queue.
        thread(isDaemon = true, name = "serial-rx") {
            try {
                while (true) {
                    val b = input.read()
                    if (b < 0) break
                    received.put(b)
                }
            } catch (_: IOException) {
            }
            ended = true
        }
    }

    private fun next(deadline: Long): Int {
        val wait = deadline - System.nanoTime()
        val b = if (wait > 0) received.poll(wait, TimeUnit.NANOSECONDS) else received.poll()
        if (b != null) return b
        if (ended) throw IOException("Verbindung zum Gerät beendet")
        throw SocketTimeoutException("keine Antwort")
    }

    fun request(method: Int, data: ByteArray = ByteArray(0), timeoutMs: Long = 2000): Frame {
        if (ended) throw IOException("Verbindung zum Gerät beendet")
        received.clear()
        index = index % 254 + 1 // 1..254 like the stock app
        output.write(encodeFrame(method, data, index))
        output.flush()
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (next(deadline) != 0x5A) Unit // line noise before the frame
        val head = ByteArray(5)
        head[0] = 0x5A
        for (i in 1 until 5) head[i] = next(deadline).toByte()
        val length = (head[3].toInt() and 0xFF) or ((head[4].toInt() and 0xFF) shl 8)
        if (length > 512) throw IOException("unglaubwürdige Frame-Länge $length")
        val frame = head.copyOf(5 + length + 2)
        for (i in 5 until frame.size) frame[i] = next(deadline).toByte()
        return decodeFrame(frame)
    }

    override fun close() {
        ended = true
        try {
            closer.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        // 115200 8N1 raw as numbers: toybox stty on the device gets the names wrong.
        private const val RAW_115200 = "0:0:18b2:0:0:0:0:0:0:0:1:0:0:0:0:0:0:0:0:0:0:0:0"

        /** "/dev/ttyS2" on the cooker, or "tcp:host:port" for the simulator. */
        fun open(spec: String): Link {
            if (spec.startsWith("tcp:")) {
                val port = spec.substringAfterLast(':').toIntOrNull() ?: throw IOException("Port fehlt: $spec")
                val socket = Socket()
                socket.connect(InetSocketAddress(spec.substring(4).substringBeforeLast(':'), port), 2000)
                socket.tcpNoDelay = true
                return Link(socket.getInputStream(), socket.getOutputStream(), socket)
            }
            try {
                Runtime.getRuntime().exec(arrayOf("toybox", "stty", "-F", spec, RAW_115200)).waitFor()
            } catch (_: IOException) {
                // No toybox here; the port keeps the settings the system gave it.
            }
            val input = FileInputStream(spec)
            val output = FileOutputStream(spec)
            return Link(input, output) {
                input.close()
                output.close()
            }
        }
    }
}
