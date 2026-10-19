package com.heymoa.project.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.note.domain.Agenda
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.shared.domain.ProposalKind
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class NoteDeletionReconnectionGroupsTest :
    DescribeSpec({
        fun meeting(id: String, second: Long, agendas: List<Agenda> = emptyList()) =
            EndedMeeting(id, id, Instant.EPOCH.plusSeconds(second), agendas, emptyList())
        val deleted = meeting(
            "B",
            2,
            listOf(
                Agenda("B1", "B", "주문", false, listOf("P1")),
                Agenda("B2", "B", "채용", false, listOf("P2")),
            ),
        )
        fun endpoint(note: String, proposal: String) =
            ProjectMeetingLinks.Endpoint(note, proposal, 1, ProposalKind.DECISION, proposal)
        fun link(source: String, sourceProposal: String, target: String, targetProposal: String) =
            ProjectMeetingLinks.MeetingLink(
                "SUCCEEDS",
                "기존 연결",
                listOf(1),
                endpoint(source, sourceProposal),
                endpoint(target, targetProposal),
            )
        val edges = listOf(
            link("B", "P1", "A", "A1"),
            link("C", "C1", "B", "P1"),
            link("B", "P2", "A", "A2"),
            link("C", "C2", "B", "P2"),
        )
        val graph = ProjectMeetingLinks(emptyList(), edges, emptyList())

        describe("삭제 영향 그룹은") {
            it("같은 회의라도 무관한 안건과 명제를 분리하고 입력 순서에 영향받지 않는다") {
                val meetings = listOf(meeting("A", 1), deleted, meeting("C", 3))
                val groups = NoteDeletionReconnectionGroups.collect(deleted, meetings, graph)
                groups.size shouldBe 2
                val reversed = NoteDeletionReconnectionGroups.collect(
                    deleted,
                    meetings.reversed(),
                    graph.copy(meetingLinks = edges.reversed()),
                )
                groups.map { it.copy(groupId = "") }.toSet() shouldBe reversed.map { it.copy(groupId = "") }.toSet()
            }
            it("같은 생존 안건이 범위를 공유하면 하나로 합쳐 결과 순서에 따른 덮어쓰기를 막는다") {
                val c = meeting("C", 3, listOf(Agenda("CA", "C", "통합 안건", false, listOf("C1", "C2"))))
                val groups = NoteDeletionReconnectionGroups.collect(deleted, listOf(meeting("A", 1), deleted, c), graph)
                groups.size shouldBe 1
                groups.single().successors.single().proposalIds shouldBe listOf("C1", "C2")
            }
            it("동시각과 미래를 선행으로 삼거나 자신을 후속으로 삼지 않는다") {
                NoteDeletionReconnectionGroups.collect(
                    deleted,
                    listOf(meeting("A", 2), deleted, meeting("C", 2)),
                    graph,
                ) shouldBe emptyList()
            }
        }
    })
