package se.idealvision.viska.voice.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import se.idealvision.viska.voice.diag.AttemptRecord
import se.idealvision.viska.voice.diag.DeviceInfo
import se.idealvision.viska.voice.diag.DiagnosticsEntry
import se.idealvision.viska.voice.diag.DiagnosticsSink

/** Where a dictation is hosted, in the order they are tried. [tag] is what diagnostics call it. */
enum class HostPath(val tag: String) {
    /** a) startForeground(microphone) in the separate DictationForegroundService. */
    SERVICE_FGS("a"),
    /** b) startForeground(microphone) on the InputMethodService itself. */
    IME_FGS("b"),
    /** c) record in the IME process without any foreground service (only while the keyboard is open). */
    IME_DIRECT("c"),
}

/**
 * Something that can run a dictation. Two kinds exist: hosted by a foreground service
 * (DictationForegroundService) and hosted by the IME process; both drive the same DictationController,
 * so the panel observes the same StateFlow whichever is used.
 */
interface DictationHost {
    val path: HostPath

    /**
     * Tries to become the host for a dictation in [lang]. Must call [done] exactly once: with null as soon as
     * the host is committed (the foreground state was granted, or none is needed) and it will now run the
     * dictation itself, or with the failure. May report asynchronously. A throw counts as a failure.
     */
    fun start(lang: String, done: (Throwable?) -> Unit)
}

/**
 * Asks [inner] again a few times when the system refuses the microphone.
 *
 * Android allows a microphone service only once it has registered the app's window as visible, which
 * happens at some point after the keyboard's first frame. There is no signal for it, so a refusal right
 * after the keyboard opened only means "too early". Any other failure is final at once.
 */
class RetryingHost(
    private val inner: DictationHost,
    private val later: (Long, () -> Unit) -> Unit,
    private val attempts: Int = 8,
    private val stepMs: Long = 150,
) : DictationHost {
    override val path get() = inner.path

    override fun start(lang: String, done: (Throwable?) -> Unit) = attempt(1, lang, done)

    private fun attempt(n: Int, lang: String, done: (Throwable?) -> Unit) {
        val report: (Throwable?) -> Unit = { error ->
            if (error is SecurityException && n < attempts) later(stepMs) { attempt(n + 1, lang, done) }
            else done(error)
        }
        try { inner.start(lang, report) } catch (e: Exception) { report(e) }
    }
}

/** What worked in this process. Lives as long as the process, so it is retried after an update or restart. */
class HostMemory {
    @Volatile var remembered: HostPath? = null
    private val _active = MutableStateFlow<HostPath?>(null)
    /** The host currently running a dictation, or null. The panel shows a notice while it is [HostPath.IME_DIRECT]. */
    val active: StateFlow<HostPath?> = _active
    fun setActive(p: HostPath?) { _active.value = p }
}

/**
 * Picks the best host: a, then b, then c, remembering a or b when it worked so later dictations skip the
 * ones that failed. Never blocks dictation: as long as one host is left it is tried after a failure.
 */
class HostSelector(
    private val hosts: List<DictationHost>,
    private val memory: HostMemory,
    private val device: DeviceInfo,
    private val diagnostics: DiagnosticsSink,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** [onAllFailed] gets the last failure when not even the last host could start. */
    fun start(lang: String, onAllFailed: (Throwable) -> Unit) {
        val remembered = memory.remembered
        val first = hosts.indexOfFirst { it.path == remembered }.coerceAtLeast(0)
        attempt(first, lang, ArrayList(), remembered == null, onAllFailed)
    }

    private fun attempt(i: Int, lang: String, attempts: MutableList<AttemptRecord>, fresh: Boolean, onAllFailed: (Throwable) -> Unit) {
        val host = hosts[i]
        var reported = false
        val done: (Throwable?) -> Unit = done@{ err ->
            if (reported) return@done
            reported = true
            if (err == null) {
                attempts += AttemptRecord.success(host.path.tag)
                // Recording without a service stops with the keyboard, so it is never settled for:
                // the next dictation tries the better hosts again.
                memory.remembered = host.path.takeIf { it != HostPath.IME_DIRECT }
                memory.setActive(host.path)
                // Only worth a record when something failed on the way or this is the first result in this process.
                if (fresh || attempts.size > 1) record(attempts, host.path)
            } else {
                attempts += AttemptRecord.failure(host.path.tag, err)
                if (i + 1 < hosts.size) attempt(i + 1, lang, attempts, fresh, onAllFailed)
                else { record(attempts, null); onAllFailed(err) }
            }
        }
        try {
            host.start(lang, done)
        } catch (e: Exception) {
            done(e)
        }
    }

    private fun record(attempts: List<AttemptRecord>, chosen: HostPath?) =
        diagnostics.record(DiagnosticsEntry(now(), device, attempts.toList(), chosen?.tag))
}
