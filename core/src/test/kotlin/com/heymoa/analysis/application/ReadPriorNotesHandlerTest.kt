package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.dto.ProposalCitationRowProjection
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
import com.heymoa.shared.infra.AnalysisProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.net.URI
import java.time.Instant

class ReadPriorNotesHandlerTest :
    DescribeSpec({
        val meetings = mockk<EndedMeetingQueryDao>()
        val proposals = mockk<ProposalQueryDao>()
        val properties = AnalysisProperties(
            AnalysisProperties.AiProperties(URI("http://ai"), URI("http://server")),
            priorNotes = 30,
        )
        val tasks = mockk<MeetingTaskStatusQueryDao>()
        val agendaLinks = mockk<ReadMeetingAgendaLinksHandler>()
        val handler = ReadPriorNotesHandler(
            meetings,
            proposals,
            properties,
            tasks,
            agendaLinks,
        )

        fun citation(revision: Long, sequence: Long, text: String) = ProposalCitationRowProjection(
            "P1", revision, "S$sequence", CitationRole.SUPPORTS, 1, "{}", sequence, text, 0, 1_000,
        )

        describe("앞선 노트의 근거 발화는") {
            it("명제의 지금 판 인용만 싣는다") {
                val head = Proposal.restore(
                    "1", ProposalKey("P1", 2), 1, ProposalKind.DECISION, ProposalStatus.OPEN, null, "목요일", 1, "{}",
                )
                every { meetings.findBefore("NOTE", 30) } returns
                    listOf(EndedMeeting("PRIOR", "지난 회의", Instant.EPOCH, emptyList(), listOf(head)))
                every { proposals.findCitations(listOf("P1")) } returns
                    listOf(citation(1, 1, "화요일 옛 근거"), citation(2, 2, "목요일 근거"))
                every { meetings.findSpeakers(any()) } returns emptyMap()

                val previous = handler.read("NOTE").single()
                val evidence = previous.proposals.single().evidence

                evidence.map { it.text } shouldContainExactly listOf("목요일 근거")
                previous.proposals.single().taskStatus shouldBe null
                previous.previousAgendas shouldBe emptyMap()
                verify { tasks wasNot Called }
                verify { agendaLinks wasNot Called }
            }
        }
        describe("옛 단일 previous 입력은") {
            it("다중 선행에서 입력 순서로 하나를 임의 선택하지 않는다") {
                val prior = listOf(
                    EndedMeeting(
                        "PRIOR",
                        "앞선 회의",
                        Instant.EPOCH,
                        listOf(com.heymoa.note.domain.Agenda("A1", "PRIOR", "안건", false, emptyList())),
                        emptyList(),
                    ),
                )
                val query = mockk<EndedMeetingQueryDao> {
                    every { findBefore("NOTE", 30) } returns prior
                    every { findSpeakers(any()) } returns emptyMap()
                }
                val citations = mockk<ProposalQueryDao> {
                    every { findCitations(emptyList()) } returns emptyList()
                }
                val taskStates = mockk<MeetingTaskStatusQueryDao> {
                    every { findByNoteIds(listOf("PRIOR")) } returns emptyMap()
                }
                val from = com.heymoa.analysis.application.dto.PriorNote.AgendaReference("PRIOR", "A1")
                val first = ReadMeetingAgendaLinksHandler.Link(
                    from,
                    com.heymoa.analysis.application.dto.PriorNote.AgendaReference("OLDER1", "A2"),
                )
                val second = ReadMeetingAgendaLinksHandler.Link(
                    from,
                    com.heymoa.analysis.application.dto.PriorNote.AgendaReference("OLDER2", "A3"),
                )
                val links = mockk<ReadMeetingAgendaLinksHandler> {
                    every { read(prior) } returnsMany listOf(listOf(first, second), listOf(second, first))
                }
                val reader = ReadPriorNotesHandler(
                    query,
                    citations,
                    properties.copy(finalSummaryInputs = true),
                    taskStates,
                    links,
                )

                repeat(2) { reader.read("NOTE").single().previousAgendas shouldBe emptyMap() }
            }
        }
    })
