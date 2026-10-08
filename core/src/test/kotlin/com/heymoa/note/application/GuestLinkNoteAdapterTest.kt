package com.heymoa.note.application

import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class GuestLinkNoteAdapterTest :
    DescribeSpec({
        describe("lockNotes") {
            it("노트 저장소의 잠금 조회에 위임한다") {
                val notes = mockk<NoteRepository>()
                every { notes.findAllByIdInForUpdate(any()) } returns emptyList()

                GuestLinkNoteAdapter(notes, mockk()).lockNotes(listOf("0K9GVJT2C4N01", "0K9GVJT2C4N02"))

                verify(exactly = 1) { notes.findAllByIdInForUpdate(listOf("0K9GVJT2C4N01", "0K9GVJT2C4N02")) }
            }
        }
    })
