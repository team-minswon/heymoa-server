package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verifyOrder
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.context.ApplicationEventPublisher
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class RecoverTranscriptionSessionsHandlerTest :
    DescribeSpec({
        describe("열린 세션을 복구하면") {
            it("noteId와 sessionId 순서로 잠근다") {
                val sessionRepository = mockk<TranscriptionSessionRepository>()
                val noteRepository = mockk<NoteRepository>()
                val eventPublisher = mockk<ApplicationEventPublisher>(relaxed = true)
                val now = Instant.parse("2026-07-29T00:00:00Z")
                val noteA = "0HZX2K7M9Q4AA"
                val noteB = "0HZX2K7M9Q4AB"
                val sessionA1 = "0HZX2K7M9Q4AC"
                val sessionA2 = "0HZX2K7M9Q4AD"
                val sessionB = "0HZX2K7M9Q4AE"
                val snapshots = listOf(
                    snapshot(noteB, sessionB),
                    snapshot(noteA, sessionA2),
                    snapshot(noteA, sessionA1),
                )
                val lockedSessions = snapshots.associate { snapshot ->
                    requireNotNull(snapshot.id) to openSession(snapshot.noteId, requireNotNull(snapshot.id), now)
                }
                val note = mockk<Note> {
                    every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                    every { pauseMeeting() } just Runs
                }
                every { sessionRepository.findAllOpen() } returns snapshots
                every { sessionRepository.findByIdForUpdate(any()) } answers {
                    lockedSessions.getValue(firstArg())
                }
                every { noteRepository.findByIdForUpdate(any()) } returns note
                val handler = RecoverTranscriptionSessionsHandler(
                    sessionRepository,
                    Clock.fixed(now, ZoneOffset.UTC),
                    eventPublisher,
                    noteRepository,
                )

                handler.run(DefaultApplicationArguments())

                verifyOrder {
                    noteRepository.findByIdForUpdate(noteA)
                    sessionRepository.findByIdForUpdate(sessionA1)
                    noteRepository.findByIdForUpdate(noteA)
                    sessionRepository.findByIdForUpdate(sessionA2)
                    noteRepository.findByIdForUpdate(noteB)
                    sessionRepository.findByIdForUpdate(sessionB)
                }
            }
        }
    })

private fun snapshot(noteId: String, sessionId: String): TranscriptionSession = mockk {
    every { this@mockk.noteId } returns noteId
    every { id } returns sessionId
}

private fun openSession(noteId: String, sessionId: String, now: Instant): TranscriptionSession = mockk {
    every { this@mockk.noteId } returns noteId
    every { id } returns sessionId
    every { status } returns TranscriptionSessionStatus.READY
    every { interrupt(TranscriptionSessionEndReason.INTERNAL_ERROR, now) } just Runs
}
