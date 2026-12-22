package com.dan.timelapse.filters

import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opencv.core.Mat

class FramesFilterTest {
    @Test
    fun cleanupRunsWhenDownstreamStopFails() {
        val failure = IllegalStateException("Output failed")
        val consumer = object : FramesConsumer {
            override fun start() {}
            override fun consume(index: Int, frame: Mat) {}
            override fun stop(canceled: Boolean) { throw failure }
        }
        var cleaned = false
        val filter = object : FramesFilter(consumer) {
            override fun consume(index: Int, frame: Mat) {}
            override fun stopFilter() { cleaned = true }
        }

        assertSame(failure, assertThrows(IllegalStateException::class.java) { filter.stop(true) })
        assertTrue(cleaned)
    }
}
