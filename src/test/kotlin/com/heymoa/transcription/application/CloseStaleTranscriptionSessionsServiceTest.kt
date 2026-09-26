package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionProperties
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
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
                every { isAbandoned(now, any()) } returns true
            }
            val note = mockk<com.heymoa.note.domain.Note> {
                every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                every { recordingSeal } returns RecordingSeal.TRUNCATED
            }
            every { sessions.findActiveAbandoned(any()) } returns listOf(TranscriptionSessionRef(sessionId, noteId))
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
            )

            service()

            verifyOrder {
                ingest.reconcileSession(sessionId)
                interrupt.interrupt(note, session, TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, now)
            }
        }
    })
