package com.nuvio.tv.core.playbackqueue

import java.io.Closeable
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

/** Each request owns a fresh listener. Android can accept a request without ever calling back. */
internal class ConnectAdvertisement<L : Any>(
    private val listener: () -> L,
    private val register: (L) -> Unit,
    private val unregister: (L) -> Unit,
    private val now: () -> Long,
) : Closeable {
    private var current: L? = null
    private var closed = false
    private var deadline = 0L
    private var backoff = 3_000L
    private var registered = false

    @Synchronized fun tick(): Boolean {
        if (closed || registered || now() < deadline) return registered
        val expired = current
        if (expired != null) {
            failed(expired)
            runCatching { unregister(expired) }
        } else {
            val next = listener()
            current = next
            deadline = now() + 12_000L
            try {
                register(next)
            } catch (_: RuntimeException) {
                failed(next)
                runCatching { unregister(next) }
            }
        }
        return registered
    }

    @Synchronized fun ready(attempt: L) {
        if (current !== attempt) {
            // Android may have rejected cancellation while registration was pending.
            runCatching { unregister(attempt) }
            return
        }
        registered = true
        backoff = 3_000L
    }

    @Synchronized fun failed(attempt: L) {
        if (current !== attempt) return
        current = null
        registered = false
        deadline = now() + backoff
        backoff = (backoff * 2).coerceAtMost(60_000L)
    }

    @Synchronized override fun close() {
        closed = true
        registered = false
        val old = current ?: return
        current = null
        runCatching { unregister(old) }
    }
}

/** Preserve the last address across restarts, even when DNS-SD is unavailable. */
internal fun ServerSocket.bindReceiver(address: InetAddress, previous: Int) {
    if (previous in 1024..65535) {
        try {
            bind(InetSocketAddress(address, previous), 4)
            return
        } catch (_: BindException) {
            // Another app may now own the previous port.
        }
    }
    bind(InetSocketAddress(address, 0), 4)
}
