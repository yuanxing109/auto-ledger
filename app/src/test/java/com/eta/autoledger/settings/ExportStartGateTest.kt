package com.eta.autoledger.settings

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class ExportStartGateTest {

    @Test
    fun `快速双击只允许一个导出任务进入`() {
        val gate = ExportStartGate()
        var filesCreated = 0

        repeat(2) {
            if (gate.tryStart()) filesCreated++
        }

        assertEquals(1, filesCreated)
    }

    @Test
    fun `并发点击只产生一个成功入口`() {
        val gate = ExportStartGate()
        val filesCreated = AtomicInteger()
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures = List(2) {
                executor.submit {
                    ready.countDown()
                    start.await()
                    if (gate.tryStart()) filesCreated.incrementAndGet()
                }
            }
            ready.await()
            start.countDown()

            futures.forEach { it.get() }
            assertEquals(1, filesCreated.get())
        } finally {
            executor.shutdownNow()
        }
    }
}
