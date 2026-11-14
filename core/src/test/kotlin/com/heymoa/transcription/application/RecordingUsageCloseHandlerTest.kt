package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.transcription.domain.TranscriptionSession
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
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
                every { usagePeriodIdOf("S") } returns null
            }

            val handler = RecordingUsageCloseHandler(sessions, audioObjects, usage)
            handler.deleteReferences("N", "P", "U")
            handler.close(mockk<TranscriptionSession> { every { id } returns "S" })

            verify(exactly = 1) { usage.tracksUsage() }
            verify(exactly = 1) { usage.usagePeriodIdOf("S") }
            confirmVerified(sessions, audioObjects, usage)
        }

        it("사용 기록 행이 없는 세션은 오디오를 읽지 않고 정산하지 않는다") {
            val sessions = mockk<TranscriptionSessionRepository> {
                every { findAllByNoteIdOrderByStartedAt("N") } returns listOf(mockk { every { id } returns "S" })
            }
            val audioObjects = mockk<AudioObjectRepository>()
            val usage = mockk<RecordingUsagePort> {
                every { tracksUsage() } returns true
                every { usagePeriodIdOf("S") } returns null
            }

            RecordingUsageCloseHandler(sessions, audioObjects, usage).deleteReferences("N", "P", "U")

            verify(exactly = 1) { sessions.findAllByNoteIdOrderByStartedAt("N") }
            verify(exactly = 1) { usage.tracksUsage() }
            verify(exactly = 1) { usage.usagePeriodIdOf("S") }
            confirmVerified(sessions, audioObjects, usage)
        }

        // 정산은 세션마다 그 세션의 기간 잔고를 먼저 잠근다. 같은 달 Free → Pro → Free 로 바뀐 공간에서 세션 id(시작) 순은 노트마다
        // 기간 순서가 달라 두 삭제가 잔고 행을 반대 순서로 잠근다. 기간 id 순이면 어느 노트든 같은 순서다
        it("노트 삭제 직전 정산은 세션 시작 순이 아니라 기간 잔고 id 순(같은 기간이면 세션 id 순)으로 정산한다") {
            val started = listOf("S1" to "P-PRO", "S2" to "P-FREE", "S3" to "P-PRO", "S0" to "P-FREE")
            val sessions = mockk<TranscriptionSessionRepository> {
                every { findAllByNoteIdOrderByStartedAt("N") } returns started.map { (sessionId, _) ->
                    mockk<TranscriptionSession> {
                        every { id } returns sessionId
                        every { audioSamples } returns 1L
                    }
                }
            }
            val audioObjects = mockk<AudioObjectRepository> {
                every { findAllByNoteIdOrderByCapture("N") } returns emptyList()
            }
            val settled = mutableListOf<String>()
            val usage = mockk<RecordingUsagePort> {
                every { tracksUsage() } returns true
                started.forEach { (sessionId, periodId) -> every { usagePeriodIdOf(sessionId) } returns periodId }
                every { settle(any(), any()) } answers { settled += firstArg<String>() }
            }

            RecordingUsageCloseHandler(sessions, audioObjects, usage).deleteReferences("N", "P", "U")

            settled shouldBe listOf("S0", "S2", "S1", "S3")
        }
    })
