package se.idealvision.viska.voice.session

/** One microphone owner per process. Ownership persists until AudioRecord has been released. */
object RecordingGate {
    private var holder: Any? = null

    @Synchronized fun tryAcquire(owner: Any): Boolean {
        if (holder != null) return false
        holder = owner
        return true
    }

    @Synchronized fun isOwnedBy(owner: Any): Boolean = holder === owner

    @Synchronized fun release(owner: Any) {
        if (holder === owner) holder = null
    }
}
