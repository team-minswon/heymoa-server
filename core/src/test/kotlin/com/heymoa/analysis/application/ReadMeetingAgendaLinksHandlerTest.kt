package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingSummaryRegion
import com.heymoa.analysis.application.dto.RelationsCallback
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.domain.Agenda
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.time.Instant

class ReadMeetingAgendaLinksHandlerTest :
    DescribeSpec({
        describe("같은 SUMMARY 의 ref 는") {
            it("캡처 뒤 원래 안건이 삭제되어 다시 만들어졌어도 새 안건의 origin 으로 푼다") {
                val first = Agenda("A1", "N1", "앞 안건", false, emptyList())
                val recreated = Agenda(
                    "A2",
                    "N1",
                    "다시 만든 안건",
                    false,
                    emptyList(),
                    origin = Agenda.Origin("R1", "a2"),
                )
                val ended = listOf(EndedMeeting("N1", "회의", Instant.EPOCH, listOf(first, recreated), emptyList()))
                val result = MeetingAgendaSummaryResult(
                    "회의",
                    emptyList(),
                    listOf(
                        MeetingAgendaSummaryResult.Section(
                            null, "다시 만든 안건", null, emptyList(), emptyList(),
                            emptyList(), emptyList(), agendaId = "DELETED", ref = "a2", proposalIds = emptyList(),
                        ),
                    ),
                    asOfSequence = 1,
                    agendaLinks = listOf(
                        MeetingRelationsResult.AgendaLink(null, "a2", "N1", "A1"),
                    ),
                )
                val meetings = mockk<EndedMeetingQueryDao> {
                    every { findSummaryCallbacks(listOf("N1")) } returns listOf(RelationsCallback("N1", "R1", "body"))
                    every { findRelationsCallbacks(listOf("N1")) } returns emptyList()
                }
                val summaries = mockk<MeetingSummaryReader> {
                    every { summary("body") } returns MeetingSummaryRegion(
                        MeetingRegionStatus.SUCCEEDED,
                        "v",
                        result,
                        null,
                        emptyList(),
                    )
                }
                val reader = ReadMeetingAgendaLinksHandler(meetings, summaries, mockk())

                val link = reader.read(ended).single()

                link.source.agendaId shouldBe "A2"
                link.target.agendaId shouldBe "A1"
            }
        }
    })
