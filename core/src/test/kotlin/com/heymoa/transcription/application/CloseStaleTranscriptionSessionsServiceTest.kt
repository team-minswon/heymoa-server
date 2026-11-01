package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import com.heymoa.transcription.domain.TranscriptionSession
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** 순서만 본다. 닫는 규칙은 `CloseStaleTranscriptionSessionsServiceIT` 가 진짜 DB 로 본다. */
class CloseStaleTranscriptionSessionsServiceTest :
    DescribeSpec({
        val now = Instant.parse("2026-09-25T00:00:00Z")
        val sessionId = "0HZX2K7M9Q4AB"
        val noteId = "0HZX2K7M9Q4AC"

        // 녹음하던 서버가 ACK 뒤 행을 남기기 전에 죽고 브라우저도 안 돌아오면, 봉인할 때 그 소리가 행에 없다
        it("버려진 세션을 봉인하기 전에 S3 에만 있던 오브젝트를 행으로 되살린다") {
            val sessions = mockk<TranscriptionSessionRepository>()
            val notes = mockk<NoteRepository>()
            val ingest = mockk<AudioIngestHandler>()
            val interrupt = mockk<InterruptOpenTranscriptionSessionHandler>()
            val session = mockk<TranscriptionSession>(relaxed = true) {
                every { staleReason(now, any()) } returns TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
            }
            val note = mockk<com.heymoa.note.domain.Note> {
                every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                every { recordingSeal } returns RecordingSeal.TRUNCATED
                every { projectId } returns "0HZX2K7M9Q4AD"
            }
            every { sessions.findStale(any(), any()) } returns listOf(TranscriptionSessionRef(sessionId, noteId))
            every { sessions.findByIdForUpdate(sessionId) } returns session
            every { notes.findByIdForUpdate(noteId) } returns note
            every { ingest.reconcileSession(sessionId) } just Runs
            every { interrupt.interrupt(note, session, TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, now) } returns
                true
            val properties = mockk<TranscriptionProperties> {
                every { watchdog } returns TranscriptionProperties.WatchdogProperties(
                    Duration.ofSeconds(30),
                    Duration.ofSeconds(60),
                )
            }
            val service = CloseStaleTranscriptionSessionsService(
                sessions,
                notes,
                properties,
                Clock.fixed(now, ZoneOffset.UTC),
                interrupt,
                ingest,
                TransactionTemplate(mockk<PlatformTransactionManager>(relaxed = true)),
                mockk<TranscriptionMetrics>(relaxed = true),
            )

            service()

            verifyOrder {
                ingest.reconcileSession(sessionId)
                interrupt.interrupt(note, session, TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, now)
            }
        }

        // codex 적대적 리뷰 P2: DB 가 75초 넘게 멎으면 그동안 리스를 못 밀어 살아 있는 부착도 식어 보인다. 복구 직후 워치독이
        // 리스 갱신보다 먼저 돌면 정상 녹음을 닫는다. 2차 P2: DB 가 아직 죽어 있는 판에 표시를 지우면 그다음 판이 복구 직후라도
        // 닫는다. 조회가 한 번 성공한 판(복구를 본 판)을 건너뛰고 그다음 판부터 닫는다
        it("DB 가 안 되는 동안은 계속 실패하고, 돌아온 첫 판은 닫지 않고 건너뛴 뒤 다음 판부터 닫는다") {
            val sessions = mockk<TranscriptionSessionRepository>()
            val notes = mockk<NoteRepository>()
            val ingest = mockk<AudioIngestHandler>()
            val interrupt = mockk<InterruptOpenTranscriptionSessionHandler>()
            val session = mockk<TranscriptionSession>(relaxed = true) {
                every { staleReason(now, any()) } returns TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
            }
            val note = mockk<com.heymoa.note.domain.Note> {
                every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                every { recordingSeal } returns RecordingSeal.TRUNCATED
                every { projectId } returns "0HZX2K7M9Q4AD"
            }
            val properties = mockk<TranscriptionProperties> {
                every { watchdog } returns TranscriptionProperties.WatchdogProperties(
                    Duration.ofSeconds(30),
                    Duration.ofSeconds(60),
                )
            }
            val down = org.springframework.dao.DataAccessResourceFailureException("db down")
            every { sessions.findStale(any(), any()) } throws down andThenThrows down andThen
                listOf(TranscriptionSessionRef(sessionId, noteId))
            every { sessions.findByIdForUpdate(sessionId) } returns session
            every { notes.findByIdForUpdate(noteId) } returns note
            every { ingest.reconcileSession(sessionId) } just Runs
            every { interrupt.interrupt(note, session, TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, now) } returns
                true
            val service = CloseStaleTranscriptionSessionsService(
                sessions,
                notes,
                properties,
                Clock.fixed(now, ZoneOffset.UTC),
                interrupt,
                ingest,
                TransactionTemplate(mockk<PlatformTransactionManager>(relaxed = true)),
                mockk<TranscriptionMetrics>(relaxed = true),
            )

            shouldThrow<org.springframework.dao.DataAccessResourceFailureException> { service() }
            shouldThrow<org.springframework.dao.DataAccessResourceFailureException> { service() }

            // 버려진 것으로 보이는 세션이 있어도 복구를 본 판은 닫지 않는다
            service()
            verify(exactly = 0) { interrupt.interrupt(any(), any(), any(), any()) }

            service()
            verify(exactly = 1) {
                interrupt.interrupt(note, session, TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, now)
            }
        }

        // 창이 끝나도록 못 붙은 세션은 재연결 SLI 의 missed 다 (APP-877)
        describe("워치독이 세션을 닫으면") {
            fun run(closed: Boolean, meters: MeterCapture): Double {
                val sessions = mockk<TranscriptionSessionRepository>()
                val notes = mockk<NoteRepository>()
                val interrupt = mockk<InterruptOpenTranscriptionSessionHandler>()
                val session = mockk<TranscriptionSession>(relaxed = true) {
                    every { staleReason(now, any()) } returns TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
                }
                val note = mockk<com.heymoa.note.domain.Note>(relaxed = true) {
                    every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                    every { projectId } returns "0HZX2K7M9Q4AD"
                }
                every { sessions.findStale(any(), any()) } returns
                    listOf(TranscriptionSessionRef(sessionId, noteId))
                every { sessions.findByIdForUpdate(sessionId) } returns session
                every { notes.findByIdForUpdate(noteId) } returns note
                every {
                    interrupt.interrupt(note, session, TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, now)
                } returns
                    closed
                val properties = mockk<TranscriptionProperties> {
                    every { watchdog } returns TranscriptionProperties.WatchdogProperties(
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(60),
                    )
                }
                CloseStaleTranscriptionSessionsService(
                    sessions,
                    notes,
                    properties,
                    Clock.fixed(now, ZoneOffset.UTC),
                    interrupt,
                    mockk<AudioIngestHandler>(relaxed = true),
                    TransactionTemplate(mockk<PlatformTransactionManager>(relaxed = true)),
                    TranscriptionMetrics(),
                )()
                return meters.counter("transcription.reattach.completed", "reason", "abandoned", "slo", "missed")
            }

            it("실제로 닫은 세션을 reattach.completed 의 missed 로 한 번 센다") {
                MeterCapture().use { meters -> run(closed = true, meters) shouldBe 1.0 }
            }

            it("이미 닫혀 있었으면 세지 않는다") {
                MeterCapture().use { meters -> run(closed = false, meters) shouldBe 0.0 }
            }
        }
    })
