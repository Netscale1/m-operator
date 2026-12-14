package com.moperator.platform

import platform.Foundation.NSDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.timeIntervalSince1970

actual class Lock actual constructor() {
    private val lock = NSRecursiveLock()
    actual fun lock() = lock.lock()
    actual fun unlock() = lock.unlock()
}

actual class IntQueue actual constructor(capacity: Int) {
    private val lock = NSRecursiveLock()
    private val items = IntArray(capacity)
    private var head = 0
    private var size = 0

    actual fun offer(value: Int): Boolean {
        lock.lock()
        try {
            if (size == items.size) return false
            items[(head + size) % items.size] = value
            size++
            return true
        } finally { lock.unlock() }
    }

    actual fun poll(): Int? {
        lock.lock()
        try {
            if (size == 0) return null
            val v = items[head]
            head = (head + 1) % items.size
            size--
            return v
        } finally { lock.unlock() }
    }
}

actual fun nanoTime(): Long = kotlin.time.TimeSource.Monotonic.markNow().let { (it - origin).inWholeNanoseconds }
private val origin = kotlin.time.TimeSource.Monotonic.markNow()

actual fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()
