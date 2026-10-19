package com.heymoa.project.application

import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisRequestKind
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.domain.Agenda
import com.heymoa.project.application.dto.NoteDeletionReconnectionInput
import com.heymoa.project.application.dto.NoteDeletionReconnectionResult
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.shared.domain.MeetingAnalysisRegion
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class ReadNoteDeletionReconnectionsHandlerTest :
    DescribeSpec({
        it("재연결 요청이 없으면 생존 회의를 추가 조회하지 않는다") {
            val requests = mockk<MeetingAnalysisRequestRepository> {
                every { findReconnections("P") } returns emptyList()
            }
            val meetings = mockk<EndedMeetingQueryDao>()
            val original = ProjectMeetingLinks(emptyList(), emptyList(), emptyList())
            val handler =
                ReadNoteDeletionReconnectionsHandler(requests, mockk(), meetings, mockk(), mockk(), mockk(), mockk())

            handler.apply("P", original, emptyList()) shouldBe original

            verify(exactly = 0) { meetings.findInProject(any(), any()) }
            verify(exactly = 0) { meetings.findReconnectionInputs(any(), any()) }
        }

        it("수락 결과가 있어도 현재 조회 범위를 재사용하고 회의를 추가 조회하지 않는다") {
            val group = NoteDeletionReconnectionInput.Group(
                "G",
                listOf("N1", "N3").map { NoteDeletionReconnectionInput.Scope(it, emptyList(), listOf("A$it")) },
                listOf(NoteDeletionReconnectionInput.Scope("N2", emptyList(), listOf("AN2"))),
            )
            val facts = listOf("N1", "N2", "N3").map {
                NoteDeletionReconnectionInput.Meeting(
                    it,
                    Instant.EPOCH,
                    null,
                    emptyList(),
                    listOf(NoteDeletionReconnectionInput.Agenda("A$it", 0, "안건", emptyList())),
                )
            }
            val input = NoteDeletionReconnectionInput("R", "P", "version", listOf(group), facts)
            val result = NoteDeletionReconnectionResult(
                "R",
                "version",
                NoteDeletionReconnectionResult.Status.SUCCEEDED,
                listOf(
                    NoteDeletionReconnectionResult.Group(
                        "G",
                        emptyList(),
                        emptyList(),
                        listOf("N1", "N3").map {
                            NoteDeletionReconnectionResult.AgendaLink(
                                NoteDeletionReconnectionResult.AgendaReference("N2", "AN2"),
                                NoteDeletionReconnectionResult.AgendaReference(it, "A$it"),
                            )
                        },
                    ),
                ),
            )
            val request = MeetingAnalysisRequest.create(
                "R",
                "N2",
                "U",
                "input",
                listOf(MeetingAnalysisRegion.RELATIONS),
                MeetingAnalysisRequestKind.NOTE_DELETION_RECONNECTION,
            ).also { it.storeCallback("result", Instant.EPOCH) }
            val requests = mockk<MeetingAnalysisRequestRepository> {
                every { findReconnections("P") } returns listOf(request)
            }
            val meetings = mockk<EndedMeetingQueryDao> {
                every { findLinkCallbacks(any()) } returns emptyList()
                every { findSummaryCallbacks(any()) } returns emptyList()
            }
            val codec = mockk<NoteDeletionReconnectionCodec> {
                every { readInput("input") } returns input
                every { readResult("result") } returns result
            }
            val original = ProjectMeetingLinks(
                listOf("N1", "N2").map { ProjectMeetingLinks.Note(it, "회의", Instant.EPOCH, emptyList()) },
                emptyList(),
                emptyList(),
            )
            val agendas = mockk<AgendaRepository> {
                every { findAllByNoteId("N3") } returns listOf(Agenda("AN3", "N3", "창 밖 안건", false, emptyList()))
            }
            val handler =
                ReadNoteDeletionReconnectionsHandler(requests, codec, meetings, mockk(), mockk(), mockk(), agendas)

            val ended = listOf("N2", "N1").map {
                EndedMeeting(it, "회의", Instant.EPOCH, listOf(Agenda("A$it", it, "안건", false, emptyList())), emptyList())
            }
            handler.apply("P", original, ended).agendaLinks shouldBe listOf(
                ProjectMeetingLinks.AgendaLink(
                    ProjectMeetingLinks.AgendaEnd("N2", "AN2"),
                    ProjectMeetingLinks.AgendaEnd("N1", "AN1"),
                ),
            )
            handler.apply("P", original, ended, singleAgendaPredecessor = true).agendaLinks shouldBe emptyList()
            every { agendas.findAllByNoteId("N3") } returns emptyList()
            handler.apply("P", original, ended, singleAgendaPredecessor = true).agendaLinks shouldBe listOf(
                ProjectMeetingLinks.AgendaLink(
                    ProjectMeetingLinks.AgendaEnd("N2", "AN2"),
                    ProjectMeetingLinks.AgendaEnd("N1", "AN1"),
                ),
            )

            verify(exactly = 0) { meetings.findReconnectionInputs(any(), any()) }
            verify(exactly = 0) { meetings.findInProject(any(), any()) }
        }
    })
