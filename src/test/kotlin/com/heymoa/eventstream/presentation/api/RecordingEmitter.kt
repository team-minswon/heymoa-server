package com.heymoa.eventstream.presentation.api

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 이벤트 하나. 주석(`: keepalive`)은 [comment] 만 있다. */
data class EmittedFrame(val name: String?, val data: Any?, val comment: String?) {
    @Suppress("UNCHECKED_CAST")
    val payload: Map<String, Any?> get() = data as Map<String, Any?>
}

/**
 * 소켓 없이 레지스트리의 연결을 돌려 보는 emitter. 보낸 이벤트를 큐에 쌓고, [complete] 를 센다. [gate] 를 주면 `ready` 다음
 * 이벤트를 보내는 자리에서 막혀 느린 클라이언트를 흉내 낸다.
 */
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

    /** 브라우저가 끊긴 것처럼 다음 전송부터 실패한다. 연결은 다음 하트비트에 스스로 빠진다. */
    fun disconnect() {
        gone = true
    }

    /** 브라우저는 붙어 있는데 서버 쪽 전송(직렬화·컨버터)이 [failure] 로 실패한다. */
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

    /** 주석을 건너뛴 다음 이벤트. */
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
