package com.moperator.platform

/** A reentrant lock shared by the UI and audio threads. */
expect class Lock() {
    fun lock()
    fun unlock()
}

inline fun <T> Lock.withLock(block: () -> T): T {
    lock()
    try { return block() } finally { unlock() }
}

/** A bounded queue of ints that any thread can offer to and the audio thread polls. */
expect class IntQueue(capacity: Int) {
    fun offer(value: Int): Boolean
    fun poll(): Int?
}

/** Monotonic time in nanoseconds. */
expect fun nanoTime(): Long

/** Wall-clock time in milliseconds. */
expect fun currentTimeMillis(): Long
