package com.moperator.platform

import java.util.concurrent.ArrayBlockingQueue

actual typealias Lock = java.util.concurrent.locks.ReentrantLock

actual class IntQueue actual constructor(capacity: Int) {
    private val queue = ArrayBlockingQueue<Int>(capacity)
    actual fun offer(value: Int): Boolean = queue.offer(value)
    actual fun poll(): Int? = queue.poll()
}

actual fun nanoTime(): Long = System.nanoTime()

actual fun currentTimeMillis(): Long = System.currentTimeMillis()
