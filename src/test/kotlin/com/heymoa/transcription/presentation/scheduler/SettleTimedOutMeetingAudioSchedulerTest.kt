package com.heymoa.transcription.presentation.scheduler

import ch.qos.logback.classic.Level
import com.heymoa.support.log.StackLogCapture
import com.heymoa.transcription.application.SettleTimedOutMeetingAudioHandler
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock

class SettleTimedOutMeetingAudioSchedulerTest {
    private val sessions = mockk<TranscriptionSessionRepository>()
    private val settle = mockk<SettleTimedOutMeetingAudioHandler>()
    private val scheduler = SettleTimedOutMeetingAudioScheduler(sessions, settle, Clock.systemUTC())

    @Test
    fun `같은 실패가 매 분 이어져도 로그는 한 번만 WARN 으로 남고 스택이 없다`() {
        every { sessions.findUnsealedMeetingEndedBefore(any()) } returns listOf(TranscriptionSessionRef("s1", "n1"))
        every { settle.settle(any(), any(), any()) } throws IllegalStateException("민감한예외메시지")

        StackLogCapture(SettleTimedOutMeetingAudioScheduler::class).use { logs ->
            repeat(3) { scheduler.run() }

            assertThat(logs.events).hasSize(1)
            assertThat(logs.events.single().level).isEqualTo(Level.WARN)
            assertThat(logs.events.single().throwableProxy).isNull()
            assertThat(logs.rendered()).contains("exception=IllegalStateException").doesNotContain("민감한예외메시지")
        }
        verify(exactly = 3) { settle.settle("n1", "s1", any()) }
    }

    @Test
    fun `실패가 풀렸다가 다시 나면 다시 한 번 남긴다`() {
        every { sessions.findUnsealedMeetingEndedBefore(any()) } returns listOf(TranscriptionSessionRef("s1", "n1"))
        every { settle.settle(any(), any(), any()) } throws IllegalStateException() andThen Unit andThenThrows
            IllegalStateException()

        StackLogCapture(SettleTimedOutMeetingAudioScheduler::class).use { logs ->
            repeat(3) { scheduler.run() }

            assertThat(logs.events).hasSize(2)
        }
    }
}
