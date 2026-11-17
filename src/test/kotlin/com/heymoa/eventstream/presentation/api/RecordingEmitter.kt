package com.heymoa.eventstream.presentation.api

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

data class EmittedFrame(val name: String?, val data: Any?, val comment: String?) {
    @Suppress("UNCHECKED_CAST")
    val payload: Map<String, Any?> get() = data as Map<String, Any?>
}

class RecordingEmitter(private val gate: CountDownLatch? = null) : SseEmitter(Duration.ofMinutes(5).toMillis()) {
    val frames = LinkedBlockingQueue<EmittedFrame>()
    private val completed = CountDownLatch(1)

    @Volatile
    var blocked = false
        private set

    @Volatile
    private var gone = false

    @Volatile
    private var broken: RuntimeException? = null

    fun disconnect() {
        gone = true
    }

    fun breakWith(failure: RuntimeException) {
        broken = failure
    }

    override fun send(builder: SseEventBuilder) {
        if (gone) throw IOException("끊김")
        broken?.let { throw it }
        var name: String? = null
        var comment: String? = null
        var data: Any? = null
        builder.build().forEach { part ->
            val value = part.data
            if (value is String) {
                value.lineSequence().forEach { line ->
                    when {
                        line.startsWith("event:") -> name = line.removePrefix("event:")
                        line.startsWith(":") -> comment = line.removePrefix(":")
                    }
                }
            } else {
                data = value
            }
        }
        if (gate != null && name != null && name != "ready") {
            blocked = true
            gate.await(10, TimeUnit.SECONDS)
        }
        frames.put(EmittedFrame(name, data, comment))
    }

    override fun complete() = completed.countDown()

    fun awaitCompleted(timeout: Duration): Boolean = completed.await(timeout.toMillis(), TimeUnit.MILLISECONDS)

    val isCompleted: Boolean get() = completed.count == 0L

    fun nextEvent(timeout: Duration = Duration.ofSeconds(5)): EmittedFrame? {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (true) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) return null
            val frame = frames.poll(remaining, TimeUnit.NANOSECONDS) ?: return null
            if (frame.name != null) return frame
        }
    }
}
