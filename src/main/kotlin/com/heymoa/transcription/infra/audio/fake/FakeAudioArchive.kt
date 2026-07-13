package com.heymoa.transcription.infra.audio.fake

import com.heymoa.transcription.application.AudioArchive
import com.heymoa.transcription.application.AudioArchiveSink
import com.heymoa.transcription.application.dto.AudioFormat
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap

@Component
@Profile("local", "test")
class FakeAudioArchive : AudioArchive {
    private val sinks = ConcurrentHashMap<String, FakeAudioArchiveSink>()

    override fun open(sessionId: String, audioFormat: AudioFormat): AudioArchiveSink {
        val sink = FakeAudioArchiveSink()
        check(sinks.putIfAbsent(sessionId, sink) == null) { "이미 열린 Fake archive입니다." }
        return sink
    }

    fun snapshot(sessionId: String): Snapshot? = sinks[sessionId]?.snapshot()

    data class Snapshot(
        val chunkCount: Int,
        val byteCount: Long,
        val completed: Boolean,
        val aborted: Boolean,
    )

    private class FakeAudioArchiveSink : AudioArchiveSink {
        private var chunkCount = 0
        private var byteCount = 0L
        private var completed = false
        private var aborted = false

        @Synchronized
        override fun write(audio: ByteArray) {
            check(!completed && !aborted) { "종료된 Fake archive입니다." }
            chunkCount += 1
            byteCount += audio.size
        }

        @Synchronized
        override fun complete() {
            check(!aborted) { "중단된 Fake archive입니다." }
            completed = true
        }

        @Synchronized
        override fun abort() {
            if (!completed) aborted = true
        }

        @Synchronized
        fun snapshot(): Snapshot = Snapshot(chunkCount, byteCount, completed, aborted)
    }
}
