package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProjectView
import com.heymoa.shared.infra.AnalysisProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.net.URI

class ReadMeetingAnalysisSourceHandlerTest :
    DescribeSpec({
        describe("새 입력 수집 설정은") {
            listOf(false, true).forEach { enabled ->
                it("설정이 ${enabled}이면 업무 상태를 필요한 경우에만 조회한다") {
                    val access = mockk<NoteAccessHandler> {
                        every { requireNoteMember("USER", "NOTE") } returns Note.create("PROJECT", "회의")
                    }
                    val projects = mockk<ProjectReader> {
                        every { findById("PROJECT") } returns ProjectView("PROJECT", "WORKSPACE", "프로젝트", 1)
                    }
                    val source = mockk<MeetingAnalysisSourceQueryDao> {
                        every { findByNoteId("NOTE") } returns MeetingAnalysisSource.Contents(
                            emptyList(),
                            emptyList(),
                            emptyList(),
                            null,
                            emptyList(),
                            emptyList(),
                            emptyList(),
                        )
                    }
                    val statuses = mapOf("PROPOSAL" to KnowledgeTaskStatus.COMPLETED)
                    val tasks = mockk<MeetingTaskStatusQueryDao> {
                        every { findByNoteIds(listOf("NOTE")) } returns statuses
                    }
                    val properties = AnalysisProperties(
                        AnalysisProperties.AiProperties(URI("http://ai"), URI("http://server")),
                        finalSummaryInputs = enabled,
                    )
                    val handler = ReadMeetingAnalysisSourceHandler(access, projects, source, tasks, properties)

                    handler("USER", "NOTE").taskStatuses shouldBe if (enabled) statuses else emptyMap()
                    verify(exactly = if (enabled) 1 else 0) { tasks.findByNoteIds(any()) }
                }
            }
        }
    })
