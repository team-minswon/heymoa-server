package com.heymoa.note.application

import com.heymoa.note.domain.Note
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.domain.ProjectView
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class RecordNoteProductEventHandlerTest :
    DescribeSpec({
        val notes = mockk<NoteRepository>()
        val projects = mockk<ProjectReader> { every { findById("P1") } returns ProjectView("P1", "W1", "프로젝트", 0L) }
        val events = mockk<ProductEvents>(relaxed = true)
        val record = RecordNoteProductEventHandler(notes, projects, events)
        fun note(startedBy: String?) = mockk<Note> {
            every { projectId } returns "P1"
            every { meetingStartedById } returns startedBy
        }

        beforeEach { clearMocks(events) }

        it("회의의 워크스페이스를 붙이고, 사람을 안 주면 회의를 시작한 사람으로 센다") {
            every { notes.findById("N1") } returns note("U-START")

            record(ProductEventName.DIARIZATION_COMPLETED, "N1")

            verify(exactly = 1) {
                events.record(ProductEvent(ProductEventName.DIARIZATION_COMPLETED, "U-START", "W1"))
            }
        }

        it("준 사람이 있으면 그 사람으로 센다") {
            every { notes.findById("N1") } returns note("U-START")

            record(ProductEventName.MEETING_ANALYSIS_FAILED, "N1", "U-REQ", mapOf("reason" to "expired"))

            verify(exactly = 1) {
                events.record(
                    ProductEvent(ProductEventName.MEETING_ANALYSIS_FAILED, "U-REQ", "W1", mapOf("reason" to "expired")),
                )
            }
        }

        it("묶을 사람이 없으면 보내지 않는다") {
            every { notes.findById("N1") } returns note(null)

            record(ProductEventName.DIARIZATION_COMPLETED, "N1")

            verify(exactly = 0) { events.record(any()) }
        }
    })
