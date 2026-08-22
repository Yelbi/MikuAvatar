package com.yelbi.miku.desktop

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * A value that costs something to work out, kept fresh off to one side.
 *
 * Everything she knows about the world outside her window — where the windows are, whether
 * something else is playing, what you are working in — comes from running a program and reading
 * its output. All of it used to be worked out on demand, from the clock that draws her, behind
 * a short cache. The cache made it rare. It did not make it safe: a `hyprctl` that takes three
 * seconds to answer is three seconds of a frozen avatar, and that is not hypothetical — the
 * same shape of mistake with Java Sound froze her solid, repeatedly, until a thread dump said
 * where she was stuck.
 *
 * So the work happens here, on a thread of its own, and the drawing thread only ever reads the
 * last answer. It may be a second out of date. It is never late.
 */
class Refreshed<T>(
    initial: T,
    private val every: Long,
    private val name: String,
    private val compute: () -> T,
) {
    @Volatile
    private var value: T = initial

    @Volatile
    private var running = true

    private val lock = ReentrantLock()
    private val wanted = lock.newCondition()

    private val worker = Thread {
        while (running) {
            runCatching { value = compute() }
            lock.withLock { runCatching { wanted.await(every, java.util.concurrent.TimeUnit.MILLISECONDS) } }
        }
    }.apply { isDaemon = true; this.name = "miku-$name"; priority = Thread.MIN_PRIORITY }

    init {
        worker.start()
    }

    /** The last answer. Never blocks, never throws. */
    val current: T get() = value

    /** Asks for a new answer now, without waiting for it. */
    fun refresh() {
        lock.withLock { wanted.signalAll() }
    }

    fun stop() {
        running = false
        refresh()
    }
}
