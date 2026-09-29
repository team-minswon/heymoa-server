package com.heymoa.note.application

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.diarization.infra.DiarizationProperties
import com.heymoa.note.application.exception.MeetingInProgressException
import com.heymoa.note.application.exception.NoteAnalyzedException
import com.heymoa.note.application.exception.NoteApprovedException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.outbox.application.OutboxEventRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

private const val USER_ID = "0HZX2K7M9Q4AA"
private const val NOTE_ID = "0HZX2K7M9Q4AB"

private fun service(
    accessHandler: NoteAccessHandler,
    noteRepository: NoteRepository,
    outboxEvents: OutboxEventRepository = mockk(relaxed = true),
    guard: NoteDeletionGuard = NoteDeletionGuard {},
) = DeleteNoteService(
    accessHandler,
    noteRepository,
    listOf(guard),
    mockk<MeetingAnalysisRequestRepository> { every { findIdsByNoteId(NOTE_ID) } returns emptyList() },
    outboxEvents,
    mockk<DiarizationProperties> { every { leaseDuration } returns Duration.ofMinutes(15) },
    Clock.fixed(Instant.parse("2026-09-29T00:00:00Z"), ZoneOffset.UTC),
)

class DeleteNoteServiceTest :
    DescribeSpec({
        describe("노트를 삭제하면") {
            listOf(MeetingStatus.NOT_STARTED, MeetingStatus.PAUSED, MeetingStatus.ENDED).forEach { status ->
                it("기록 중이 아닌 $status 노트는 락을 획득해 지운다") {
                    val accessHandler = mockk<NoteAccessHandler>()
                    val noteRepository = mockk<NoteRepository>()
                    val service = service(accessHandler, noteRepository)
                    val note = mockk<Note> { every { meetingStatus } returns status }
                    every { accessHandler.requireNoteMemberForUpdate(USER_ID, NOTE_ID) } returns note
                    every { noteRepository.delete(note) } just runs

                    service(USER_ID, NOTE_ID)

                    verify(exactly = 1) { accessHandler.requireNoteMemberForUpdate(USER_ID, NOTE_ID) }
                    verify(exactly = 1) { noteRepository.delete(note) }
                }
            }

            it("기록 중이면 지우지 않고 예외를 던진다") {
                val accessHandler = mockk<NoteAccessHandler>()
                val noteRepository = mockk<NoteRepository>()
                val service = service(accessHandler, noteRepository)
                val note = mockk<Note> { every { meetingStatus } returns MeetingStatus.IN_PROGRESS }
                every { accessHandler.requireNoteMemberForUpdate(USER_ID, NOTE_ID) } returns note

                shouldThrow<MeetingInProgressException> { service(USER_ID, NOTE_ID) }

                verify(exactly = 0) { noteRepository.delete(any()) }
            }

            it("승인 근거가 된 회의면 지우지 않고 예외를 던진다") {
                val accessHandler = mockk<NoteAccessHandler>()
                val noteRepository = mockk<NoteRepository>()
                val service = service(accessHandler, noteRepository) { throw NoteApprovedException() }
                val note = mockk<Note> { every { meetingStatus } returns MeetingStatus.ENDED }
                every { accessHandler.requireNoteMemberForUpdate(USER_ID, NOTE_ID) } returns note

                shouldThrow<NoteApprovedException> { service(USER_ID, NOTE_ID) }

                verify(exactly = 0) { noteRepository.delete(any()) }
            }

            it("분석이 끝난 회의면 권한을 본 뒤 막고 지우지도 정리를 남기지도 않는다") {
                val accessHandler = mockk<NoteAccessHandler>()
                val noteRepository = mockk<NoteRepository>()
                val outboxEvents = mockk<OutboxEventRepository>(relaxed = true)
                val service = service(accessHandler, noteRepository, outboxEvents) { throw NoteAnalyzedException() }
                val note = mockk<Note> { every { meetingStatus } returns MeetingStatus.ENDED }
                every { accessHandler.requireNoteMemberForUpdate(USER_ID, NOTE_ID) } returns note

                shouldThrow<NoteAnalyzedException> { service(USER_ID, NOTE_ID) }

                verify(exactly = 1) { accessHandler.requireNoteMemberForUpdate(USER_ID, NOTE_ID) }
                verify(exactly = 0) { noteRepository.delete(any()) }
                verify(exactly = 0) { outboxEvents.save(any()) }
            }
        }
    })
