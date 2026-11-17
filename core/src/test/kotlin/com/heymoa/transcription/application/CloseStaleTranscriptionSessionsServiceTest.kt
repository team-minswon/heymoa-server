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

class CloseStaleTranscriptionSessionsServiceTest :
    DescribeSpec({
        val now = Instant.parse("2026-09-25T00:00:00Z")
        val sessionId = "0HZX2K7M9Q4AB"
        val noteId = "0HZX2K7M9Q4AC"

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

            service()
            verify(exactly = 0) { interrupt.interrupt(any(), any(), any(), any()) }

            service()
            verify(exactly = 1) {
                interrupt.interrupt(note, session, TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, now)
            }
        }

        it("한 세션을 닫다가 실패해도 나머지 세션은 닫고, 다음 판에도 실패한 세션에 막히지 않는다") {
            val brokenSessionId = "0HZX2K7M9Q4AE"
            val brokenNoteId = "0HZX2K7M9Q4AA"
            val sessions = mockk<TranscriptionSessionRepository>()
            val notes = mockk<NoteRepository>()
            val interrupt = mockk<InterruptOpenTranscriptionSessionHandler>()
            val session = mockk<TranscriptionSession>(relaxed = true) {
                every { staleReason(now, any()) } returns TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
            }
            val brokenSession = mockk<TranscriptionSession>(relaxed = true) {
                every { staleReason(now, any()) } returns TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
            }
            val note = mockk<com.heymoa.note.domain.Note>(relaxed = true) {
                every { meetingStatus } returns MeetingStatus.IN_PROGRESS
            }
            val brokenNote = mockk<com.heymoa.note.domain.Note>(relaxed = true) {
                every { meetingStatus } returns MeetingStatus.IN_PROGRESS
            }
            every { sessions.findStale(any(), any()) } returns listOf(
                TranscriptionSessionRef(brokenSessionId, brokenNoteId),
                TranscriptionSessionRef(sessionId, noteId),
            )
            every { sessions.findByIdForUpdate(brokenSessionId) } returns brokenSession
            every { sessions.findByIdForUpdate(sessionId) } returns session
            every { notes.findByIdForUpdate(brokenNoteId) } returns brokenNote
            every { notes.findByIdForUpdate(noteId) } returns note
            every { interrupt.interrupt(brokenNote, brokenSession, any(), now) } throws IllegalStateException("깨진 행")
            every { interrupt.interrupt(note, session, any(), now) } returns true
            val properties = mockk<TranscriptionProperties> {
                every { watchdog } returns TranscriptionProperties.WatchdogProperties(
                    Duration.ofSeconds(30),
                    Duration.ofSeconds(60),
                )
            }
            val transactions = mockk<PlatformTransactionManager>(relaxed = true)
            val service = CloseStaleTranscriptionSessionsService(
                sessions,
                notes,
                properties,
                Clock.fixed(now, ZoneOffset.UTC),
                interrupt,
                mockk<AudioIngestHandler>(relaxed = true),
                TransactionTemplate(transactions),
                mockk<TranscriptionMetrics>(relaxed = true),
            )

            service()
            service()

            verify(exactly = 2) { interrupt.interrupt(note, session, any(), now) }
            verify(exactly = 2) { transactions.rollback(any()) }
            verify(exactly = 2) { transactions.commit(any()) }
        }

        it("DB 가 멎으면 판을 끝내고 실패를 올리지만, 한 행의 제약 위반은 그 세션만 건너뛴다") {
            val sessions = mockk<TranscriptionSessionRepository>()
            val notes = mockk<NoteRepository>()
            val interrupt = mockk<InterruptOpenTranscriptionSessionHandler>()
            val session = mockk<TranscriptionSession>(relaxed = true) {
                every { staleReason(now, any()) } returns TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
            }
            val note = mockk<com.heymoa.note.domain.Note>(relaxed = true) {
                every { meetingStatus } returns MeetingStatus.IN_PROGRESS
            }
            every { sessions.findStale(any(), any()) } returns listOf(TranscriptionSessionRef(sessionId, noteId))
            every { sessions.findByIdForUpdate(sessionId) } returns session
            every { notes.findByIdForUpdate(noteId) } returns note
            every { interrupt.interrupt(note, session, any(), now) } throws
                org.springframework.dao.DataIntegrityViolationException("제약 위반") andThenThrows
                org.springframework.dao.DataAccessResourceFailureException("db down")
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
                mockk<AudioIngestHandler>(relaxed = true),
                TransactionTemplate(mockk<PlatformTransactionManager>(relaxed = true)),
                mockk<TranscriptionMetrics>(relaxed = true),
            )

            service()

            shouldThrow<org.springframework.dao.DataAccessResourceFailureException> { service() }
        }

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
