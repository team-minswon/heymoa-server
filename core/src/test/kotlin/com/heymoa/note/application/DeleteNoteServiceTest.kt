package com.heymoa.note.application

import com.heymoa.note.application.NoteAccessHandler.NoteWithProject
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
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
        describe("사람이 노트를 지우면") {
            it("관리자 잠금을 지난 노트만 재연결을 걸고 지운다") {
                val access = mockk<NoteAccessHandler>()
                val deletion = mockk<NoteDeletionHandler>()
                val locked = mockk<NoteWithProject>()
                every { access.requireNoteAdminForDeletion(USER_ID, NOTE_ID) } returns locked
                every { deletion.delete(locked, USER_ID, reconnect = true) } just runs

                DeleteNoteService(access, deletion)(USER_ID, NOTE_ID)

                verify(exactly = 1) { deletion.delete(locked, USER_ID, reconnect = true) }
            }

            it("관리자가 아니면 아무것도 지우지 않는다") {
                val access = mockk<NoteAccessHandler>()
                val deletion = mockk<NoteDeletionHandler>()
                every { access.requireNoteAdminForDeletion(USER_ID, NOTE_ID) } throws WorkspaceAccessDeniedException()

                shouldThrow<WorkspaceAccessDeniedException> { DeleteNoteService(access, deletion)(USER_ID, NOTE_ID) }

                verify(exactly = 0) { deletion.delete(any(), any(), any()) }
            }
        }
    })
