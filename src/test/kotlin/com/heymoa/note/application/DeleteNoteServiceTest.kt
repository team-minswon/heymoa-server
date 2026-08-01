package com.heymoa.note.application

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.note.application.exception.MeetingInProgressException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify

private const val USER_ID = "0HZX2K7M9Q4AA"
private const val NOTE_ID = "0HZX2K7M9Q4AB"

class DeleteNoteServiceTest :
    DescribeSpec({
        describe("노트를 삭제하면") {
            listOf(MeetingStatus.NOT_STARTED, MeetingStatus.PAUSED, MeetingStatus.ENDED).forEach { status ->
                it("기록 중이 아닌 $status 노트는 락을 획득해 지운다") {
                    val accessHandler = mockk<NoteAccessHandler>()
                    val noteRepository = mockk<NoteRepository>()
                    val approvalRepository = mockk<ToolApprovalRepository>()
                    val service = DeleteNoteService(accessHandler, noteRepository, approvalRepository)
                    val note = mockk<Note> { every { meetingStatus } returns status }
                    every { accessHandler.requireNoteMemberForUpdate(USER_ID, NOTE_ID) } returns note
                    every { approvalRepository.deleteByNoteId(NOTE_ID) } returns 2
                    every { noteRepository.delete(note) } just runs

                    service(USER_ID, NOTE_ID)

                    verify(exactly = 1) { accessHandler.requireNoteMemberForUpdate(USER_ID, NOTE_ID) }
                    // 승인 행은 CASCADE가 못 닿아 서비스가 직접 지운다.
                    verify(exactly = 1) { approvalRepository.deleteByNoteId(NOTE_ID) }
                    verify(exactly = 1) { noteRepository.delete(note) }
                }
            }

            it("기록 중이면 지우지 않고 예외를 던진다") {
                val accessHandler = mockk<NoteAccessHandler>()
                val noteRepository = mockk<NoteRepository>()
                val approvalRepository = mockk<ToolApprovalRepository>()
                val service = DeleteNoteService(accessHandler, noteRepository, approvalRepository)
                val note = mockk<Note> { every { meetingStatus } returns MeetingStatus.IN_PROGRESS }
                every { accessHandler.requireNoteMemberForUpdate(USER_ID, NOTE_ID) } returns note

                shouldThrow<MeetingInProgressException> { service(USER_ID, NOTE_ID) }

                verify(exactly = 0) { approvalRepository.deleteByNoteId(any()) }
                verify(exactly = 0) { noteRepository.delete(any()) }
            }
        }
    })
