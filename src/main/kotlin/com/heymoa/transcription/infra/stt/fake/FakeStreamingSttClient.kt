package com.heymoa.transcription.infra.stt.fake

import com.heymoa.transcription.application.StreamingSttClient
import com.heymoa.transcription.application.StreamingSttConnection
import com.heymoa.transcription.application.StreamingSttEvent
import com.heymoa.transcription.application.dto.AudioFormat
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap

@Component
@Profile("local", "test")
class FakeStreamingSttClient : StreamingSttClient {
    private val connections = ConcurrentHashMap<String, FakeStreamingSttConnection>()

    override fun open(
        sessionId: String,
        audioFormat: AudioFormat,
        onEvent: (StreamingSttEvent) -> Unit,
    ): StreamingSttConnection {
        val connection = FakeStreamingSttConnection(onEvent)
        check(connections.putIfAbsent(sessionId, connection) == null) { "이미 열린 Fake STT 연결입니다." }
        return connection
    }

    fun connection(sessionId: String): FakeStreamingSttConnection =
        checkNotNull(connections[sessionId]) { "Fake STT 연결을 찾을 수 없습니다." }
}

class FakeStreamingSttConnection(
    private val onEvent: (StreamingSttEvent) -> Unit,
) : StreamingSttConnection {
    private var chunkCount = 0
    private var closed = false

    @Synchronized
    override fun send(audio: ByteArray) {
        check(!closed) { "종료된 Fake STT 연결입니다." }
        chunkCount += 1
        val segmentKey = "fake-${(chunkCount + 1) / 2}"
        if (chunkCount % 2 == 1) {
            emitPartial(segmentKey, "안녕하세요")
        } else {
            emitFinal(segmentKey, "안녕하세요 반갑습니다", null, null)
        }
    }

    @Synchronized
    override fun finish() {
        if (closed) return
        if (chunkCount % 2 == 1) {
            emitFinal("fake-${(chunkCount + 1) / 2}", "안녕하세요 반갑습니다", null, null)
        }
        closed = true
    }

    @Synchronized
    override fun abort() {
        closed = true
    }

    fun emitPartial(segmentKey: String, text: String) {
        onEvent(StreamingSttEvent.Partial(segmentKey, text))
    }

    fun emitFinal(
        segmentKey: String,
        text: String,
        startedAtMs: Long?,
        endedAtMs: Long?,
    ) {
        onEvent(StreamingSttEvent.Final(segmentKey, text, startedAtMs, endedAtMs))
    }

    fun emitFailure(reason: String, retryable: Boolean) {
        onEvent(StreamingSttEvent.Failure(reason, retryable))
    }
}
