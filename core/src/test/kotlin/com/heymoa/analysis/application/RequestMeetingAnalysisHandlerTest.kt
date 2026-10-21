package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.ResolveMeetingAnalysisRequesterHandler
import com.heymoa.note.domain.Note
import com.heymoa.shared.infra.AnalysisRequestMetrics
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

private const val NOTE_ID = "0HZX2K7M9Q4AB"
private const val RESOLVED = "0HZUSER0001AB"

class RequestMeetingAnalysisHandlerTest :
    DescribeSpec({
        describe("풀린 요청자가 접수를 잡기 전에 떠나면") {
            it("새 요청자를 찾지 않고 거절을 그대로 올리며 따로 센다") {
                val notes = mockk<NoteRepository>()
                val capture = mockk<CaptureMeetingAnalysisRequestHandler>()
                val requesters = mockk<ResolveMeetingAnalysisRequesterHandler>()
                val metrics = mockk<AnalysisRequestMetrics>(relaxed = true)
                val note = Note.create("0HZPROJ0001AB", "회의")
                every { notes.findById(NOTE_ID) } returns note
                every { requesters.resolve(note) } returns RESOLVED
                every {
                    capture.automatic(RESOLVED, NOTE_ID, any(), MeetingAnalysisStage.RELATIONS_RETRY)
                } throws WorkspaceNotFoundException()
                val handler = RequestMeetingAnalysisHandler(
                    notes,
                    mockk(),
                    mockk(),
                    mockk(),
                    mockk(),
                    mockk(),
                    capture,
                    requesters,
                    metrics,
                )

                shouldThrow<WorkspaceNotFoundException> { handler.retryRelations(NOTE_ID) }

                verify(exactly = 1) { metrics.requesterLeft() }
                verify(exactly = 1) { requesters.resolve(note) }
            }
        }
    })
