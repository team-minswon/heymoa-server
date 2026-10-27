package com.heymoa.project.application

import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class GetKnowledgeSourcesServiceIT(
    private val getKnowledgeSourcesService: GetKnowledgeSourcesService,
    private val updateProjectTaskService: UpdateProjectTaskService,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    /** 회의에서 승격된 할 일도 멤버가 고치면 지금 판은 그 회의가 승인한 내용이 아니다. */
    @Test
    fun `준 판을 멤버가 쓴 할 일을 가려낸다`() {
        val f = fixtures.memberWithNote()
        val approval = fixtures.meetingApproval(f)
        val approved = fixtures.task(f.projectId, "회의에서 정한 일", approvalId = approval.id)
        val edited = fixtures.task(f.projectId, "회의에서 정했다가 고친 일", approvalId = approval.id)
        val typed = fixtures.task(f.projectId, "멤버가 적은 일")
        updateProjectTaskService(
            UpdateProjectTaskCommand(
                f.userId,
                f.workspaceId,
                f.projectId,
                requireNotNull(edited.id),
                edited.revision,
                "고친 내용",
                KnowledgeTaskStatus.OPEN,
                null,
                null,
            ),
        )

        fun ref(id: String?, revision: Long) = KnowledgeReference(requireNotNull(id), revision)

        val current = getKnowledgeSourcesService(
            f.userId,
            f.workspaceId,
            listOf(ref(approved.id, 1), ref(edited.id, 2), ref(typed.id, 1)),
        )
        // 1판을 읽은 뒤 멤버가 2판을 쓴 경우 — 응답에 실린 1판은 여전히 회의가 승인한 것이다
        val readBeforeEdit = getKnowledgeSourcesService(f.userId, f.workspaceId, listOf(ref(edited.id, 1)))

        assertThat(current.taskRevisedBy).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                requireNotNull(edited.id) to ProjectTaskChangeSource.MEMBER,
                requireNotNull(typed.id) to ProjectTaskChangeSource.MEMBER,
            ),
        )
        assertThat(readBeforeEdit.taskRevisedBy).isEmpty()
    }

    @Test
    fun `항목과 관계가 나온 회의와 그 제목을 읽는다`() {
        val f = fixtures.memberWithNote(title = "결제 회의")
        val approval = fixtures.meetingApproval(f)
        val (decision, previous) = fixtures.approvedNodes(
            f,
            ProposalKind.DECISION to "3회",
            ProposalKind.DECISION to "5회",
            approval = approval,
        )
        val relation = fixtures.knowledgeRelation(
            f.projectId,
            approval.id,
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, decision.itemId),
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, previous.itemId),
        )
        val relationId = requireNotNull(relation.id)

        val sources = getKnowledgeSourcesService(f.userId, f.workspaceId, listOf(decision), listOf(relationId))

        assertThat(sources.itemMeetings).isEqualTo(mapOf(decision.itemId to listOf(f.noteId)))
        assertThat(sources.relationMeetings).isEqualTo(mapOf(relationId to f.noteId))
        assertThat(sources.meetingTitles).isEqualTo(mapOf(f.noteId to "결제 회의"))
    }

    /** 결과의 ID 는 앞선 조회가 이미 걸렀지만, 이 조회도 스스로 워크스페이스로 묶는다 — 남의 회의 제목이 새지 않게. */
    @Test
    fun `남의 워크스페이스 항목과 회의는 섞여 와도 나오지 않는다`() {
        val f = fixtures.memberWithNote()
        val other = fixtures.memberWithNote(title = "남의 회의")
        val (theirs) = fixtures.approvedNodes(other, ProposalKind.DECISION to "남의 결정")

        val sources = getKnowledgeSourcesService(
            f.userId,
            f.workspaceId,
            listOf(theirs),
            noteIds = listOf(other.noteId),
        )

        assertThat(sources.itemMeetings).isEmpty()
        assertThat(sources.meetingTitles).isEmpty()
    }
}
