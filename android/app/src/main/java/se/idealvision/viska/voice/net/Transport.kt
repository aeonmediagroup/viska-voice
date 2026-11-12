package se.idealvision.viska.voice.net

import se.idealvision.viska.voice.ui.UiText

/** Callbacks from a transport connection. Called from arbitrary threads. */
interface TransportListener {
    fun onOpen()
    fun onText(text: String)
    /** Peer closed or connection ended cleanly. */
    fun onClosed()
    fun onFailure(reason: UiText)
}

interface Connection {
    fun sendText(text: String): Boolean
    fun sendBinary(data: ByteArray): Boolean
    /** Bytes enqueued but not yet written to the socket (for back-pressure). */
    fun queuedBytes(): Long
    /** Graceful close (already queued messages are still delivered). */
    fun close()
    /** Immediate teardown. */
    fun abort()
}

/** Abstraction over the WebSocket so DictationSession is testable. Listener callbacks must NOT be invoked synchronously from within [open]. [url] is the full ws(s):// URL. */
interface Transport {
    fun open(url: String, token: String, listener: TransportListener): Connection
}
