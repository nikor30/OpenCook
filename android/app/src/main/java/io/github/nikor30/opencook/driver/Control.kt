package io.github.nikor30.opencook.driver

/** A request from elsewhere that waits for someone at the cooker. */
class Pending(val action: String, val job: Job?, val change: Change?, val source: String, val expiresAt: Long)

class Notice(val id: Int, val title: String?, val text: String, val expiresAt: Long)

/**
 * The rule that makes remote control safe: heat and blade only start when someone is at the
 * cooker. A touch on its screen is that someone. Whatever comes over the network and would start
 * or raise heat or blade becomes a [Pending] request, which only the screen can confirm.
 * Stopping, pausing, taring and turning things down never wait.
 */
class Control(val cooker: Cooker, private val now: () -> Long = System::currentTimeMillis) {
    private var held: Pending? = null
    private var shown: Notice? = null
    private var counter = 0
    var onChange: () -> Unit = {}

    val pending: Pending? @Synchronized get() = held?.takeIf { it.expiresAt > now() }.also { held = it }
    val notice: Notice? @Synchronized get() = shown?.takeIf { it.expiresAt > now() }.also { shown = it }

    @Synchronized private fun hold(request: Pending?) {
        held = request
    }

    private fun ask(action: String, job: Job?, change: Change?, source: String): Boolean {
        hold(Pending(action, job, change, source.take(40), now() + PENDING_MS))
        onChange()
        return true
    }

    // ---- from the network: true = waits for a confirmation at the cooker ----

    fun requestStart(job: Job, source: String): Boolean {
        cooker.check(job)
        return ask("start", job, null, source)
    }

    fun requestResume(source: String): Boolean {
        cooker.job ?: throw ControlError("Es gibt keinen pausierten Lauf von OpenCook.")
        return ask("resume", null, null, source)
    }

    fun requestAdjust(change: Change, source: String): Boolean {
        change.validate()
        val job = cooker.job ?: throw ControlError("Es läuft kein von OpenCook gestarteter Lauf.")
        if (raises(change, job, cooker.state.remainingS ?: job.durationS)) return ask("adjust", null, change, source)
        cooker.adjust(change)
        return false
    }

    // ---- on the cooker's own screen ----

    /** [shown]: the request the hand said yes to; one that took its place meanwhile has to be asked again. */
    fun confirm(shown: Pending? = pending) {
        val request = synchronized(this) {
            val now = pending ?: throw ControlError("Es gibt nichts zu bestätigen.")
            if (now !== shown) throw ControlError("Die Anfrage hat sich geändert.")
            now.also { held = null }
        }
        onChange()
        when (request.action) {
            "start" -> cooker.start(request.job!!)
            "adjust" -> cooker.adjust(request.change!!)
            "resume" -> cooker.resume()
        }
    }

    fun reject() {
        hold(null)
        onChange()
    }

    // ---- from anywhere ----

    fun stop() {
        reject()
        cooker.stop()
    }

    fun show(title: String?, text: String, durationS: Int) {
        synchronized(this) { shown = Notice(++counter, title?.take(60), text.take(240), now() + durationS.coerceIn(3, 600) * 1000L) }
        onChange()
    }

    fun dismiss() {
        synchronized(this) { shown = null }
        onChange()
    }

    companion object {
        const val PENDING_MS = 120_000L

        /** Whether a change turns heat or blade up, reverses the blade, or keeps it running longer. */
        fun raises(change: Change, job: Job, leftS: Int = job.durationS) =
            (change.tempC != null && change.tempC > (job.tempC ?: 0)) ||
                (change.speedLevel != null && change.speedLevel > (job.speedLevel ?: 0)) ||
                (change.reverse != null && change.reverse != job.reverse) ||
                (change.durationS != null && change.durationS > leftS)
    }
}
