package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.transcription.domain.TranscriptionSession
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class RecordingUsageCloseHandlerTest :
    DescribeSpec({
        it("집행 목록이 비면 세션 닫힘·노트 삭제가 세션·오디오를 읽지 않고 사용량을 건드리지 않는다") {
            val sessions = mockk<TranscriptionSessionRepository>()
            val audioObjects = mockk<AudioObjectRepository>()
            val usage = mockk<RecordingUsagePort> {
                every { tracksUsage() } returns false
                every { hasUsage("S") } returns false
            }

            val handler = RecordingUsageCloseHandler(sessions, audioObjects, usage)
            handler.deleteReferences("N", "P", "U")
            handler.close(mockk<TranscriptionSession> { every { id } returns "S" }, "P")

            verify(exactly = 1) { usage.tracksUsage() }
            verify(exactly = 1) { usage.hasUsage("S") }
            confirmVerified(sessions, audioObjects, usage)
        }

        it("사용 기록 행이 없는 세션은 오디오를 읽지 않고 정산하지 않는다") {
            val sessions = mockk<TranscriptionSessionRepository> {
                every { findAllByNoteIdOrderByStartedAt("N") } returns listOf(mockk { every { id } returns "S" })
            }
            val audioObjects = mockk<AudioObjectRepository>()
            val usage = mockk<RecordingUsagePort> {
                every { tracksUsage() } returns true
                every { hasUsage("S") } returns false
            }

            RecordingUsageCloseHandler(sessions, audioObjects, usage).deleteReferences("N", "P", "U")

            verify(exactly = 1) { sessions.findAllByNoteIdOrderByStartedAt("N") }
            verify(exactly = 1) { usage.tracksUsage() }
            verify(exactly = 1) { usage.hasUsage("S") }
            confirmVerified(sessions, audioObjects, usage)
        }
    })
