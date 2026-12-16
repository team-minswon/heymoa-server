package com.heymoa.project.application

import com.heymoa.project.application.dto.CreateProjectDecisionCommand
import com.heymoa.project.application.dto.EndProjectDecisionCommand
import com.heymoa.project.application.dto.ProjectDecisionRef
import com.heymoa.project.application.dto.ProjectDecisionResult
import com.heymoa.project.application.dto.ProjectKnowledgeListQuery
import com.heymoa.project.application.dto.SupersedeProjectDecisionCommand
import com.heymoa.project.application.dto.UpdateProjectDecisionCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class ProjectDecisionServiceIT(
    private val create: CreateProjectDecisionService,
    private val update: UpdateProjectDecisionService,
    private val end: EndProjectDecisionService,
    private val supersede: SupersedeProjectDecisionService,
    private val list: ListProjectDecisionsService,
    private val get: GetProjectDecisionService,
    private val revisions: GetProjectDecisionRevisionsService,
    private val internalList: ListProjectKnowledgeService,
    private val changes: GetProjectKnowledgeChangesService,
    private val dao: ProjectKnowledgeQueryDao,
    private val projects: ProjectRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var f: MemberWithNote
    private lateinit var meeting: String
    private lateinit var issue: String

    @BeforeEach
    fun prepare() {
        f = fixtures.memberWithNote()
        val nodes = fixtures.approvedNodes(f, ProposalKind.DECISION to "회의 결정", ProposalKind.ISSUE to "쟁점")
        meeting = nodes[0].itemId
        issue = nodes[1].itemId
    }

    @Test
    fun `회의 결정과 직접 만든 결정이 한 목록에서 커서로 이어진다`() {
        val made = (1..2).map { make("직접 $it").decisionId }

        val first = list(f.userId, f.workspaceId, f.projectId, true, null, 2)
        val rest = list(f.userId, f.workspaceId, f.projectId, true, first.nextId, 2)

        assertThat(first.hasMore).isTrue()
        assertThat(rest.hasMore).isFalse()
        val all = first.decisions + rest.decisions
        assertThat(all.map { it.decisionId }).isEqualTo((made + meeting).sorted())
        assertThat(all.single { it.decisionId == meeting }.note?.noteId).isEqualTo(f.noteId)
        assertThat(all.single { it.decisionId == made[0] }).satisfies({
            assertThat(it.createdBy).isEqualTo(f.userId)
            assertThat(it.note).isNull()
            assertThat(it.current).isTrue()
        })
        assertThatThrownBy { list(f.userId, f.workspaceId, f.projectId, true, issue, 2) }
            .isInstanceOf(ProjectKnowledgePageInvalidException::class.java)
    }

    @Test
    fun `회의 결정을 고치면 판과 이력이 늘고 내부 조회와 변경분도 새 내용을 준다`() {
        make("먼저 있던 결정")
        val before = approvalVersion()

        val result = update(UpdateProjectDecisionCommand(ref(meeting, 1), "고친 결정"))

        assertThat(result.revision).isEqualTo(2)
        assertThat(result.edited).isTrue()
        assertThat(approvalVersion()).isEqualTo(before + 1)
        assertThat(history(meeting)).containsExactly(
            Triple(1L, "회의 결정", null),
            Triple(2L, "고친 결정", f.userId),
        )
        assertThat(internal().single { it.reference.itemId == meeting }).satisfies({
            assertThat(it.reference.revision).isEqualTo(2)
            assertThat(it.content).isEqualTo("고친 결정")
        })
        val changed = changes(f.userId, f.workspaceId, f.projectId, before, null, 10)
        assertThat(changed.items.map { it.content }).containsExactly("고친 결정")
        val ranked = listOf(KnowledgeReference(meeting, 2))
        assertThat(dao.rankedNodes(f.projectId, ranked, true, null, null, 5).map { it.content })
            .containsExactly("고친 결정")
        assertThat(dao.nodeOrigins(f.projectId, listOf(meeting)).single().content).isEqualTo("고친 결정")
    }

    @Test
    fun `내용이 같으면 판도 이력도 프로젝트 판도 그대로다`() {
        val before = approvalVersion()

        val result = update(UpdateProjectDecisionCommand(ref(meeting, 1), "회의 결정"))

        assertThat(result.revision).isEqualTo(1)
        assertThat(result.edited).isFalse()
        assertThat(approvalVersion()).isEqualTo(before)
        assertThat(history(meeting)).containsExactly(Triple(1L, "회의 결정", null))
    }

    @Test
    fun `끝낸 결정은 기본 목록에서 빠지고 끝낸 사람과 사유가 남으며 다시 쓸 수 없다`() {
        val made = make("직접 결정").decisionId
        val before = approvalVersion()

        listOf(meeting, made).forEach { end(EndProjectDecisionCommand(ref(it, 1), "더 쓰지 않음")) }

        assertThat(list(f.userId, f.workspaceId, f.projectId, true, null, 10).decisions).isEmpty()
        val all = list(f.userId, f.workspaceId, f.projectId, false, null, 10).decisions
        assertThat(all).hasSize(2).allSatisfy({
            assertThat(it.current).isFalse()
            assertThat(it.end?.endedBy).isEqualTo(f.userId)
            assertThat(it.end?.reason).isEqualTo("더 쓰지 않음")
        })
        assertThat(changes(f.userId, f.workspaceId, f.projectId, before, null, 10).endedItemIds)
            .containsExactlyInAnyOrder(meeting, made)
        listOf(meeting, made).forEach {
            assertThatThrownBy { update(UpdateProjectDecisionCommand(ref(it, 1), "다시")) }
                .isInstanceOf(ProjectKnowledgeConflictException::class.java)
            assertThatThrownBy { end(EndProjectDecisionCommand(ref(it, 1), "또")) }
                .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        }
    }

    @Test
    fun `대체하면 이전 결정이 끝나고 두 결정을 서로 찾는다`() {
        val next = supersede(SupersedeProjectDecisionCommand(ref(meeting, 1), "새 결정"))

        assertThat(next.current).isTrue()
        val old = detail(meeting).decision
        assertThat(old.current).isFalse()
        assertThat(old.end?.supersededBy?.decisionId).isEqualTo(next.decisionId)
        assertThat(detail(next.decisionId).supersedes.map { it.decisionId }).containsExactly(meeting)
        assertThat(internal().map { it.content }).containsExactly("새 결정")
    }

    @Test
    fun `낡은 판으로 고치거나 끝내거나 대체하면 충돌이고 아무것도 바뀌지 않는다`() {
        update(UpdateProjectDecisionCommand(ref(meeting, 1), "먼저 고침"))
        val before = approvalVersion()

        listOf<() -> Unit>(
            { update(UpdateProjectDecisionCommand(ref(meeting, 1), "늦게 고침")) },
            { end(EndProjectDecisionCommand(ref(meeting, 1), "늦게 끝냄")) },
            { supersede(SupersedeProjectDecisionCommand(ref(meeting, 1), "늦게 대체")) },
        ).forEach { assertThatThrownBy { it() }.isInstanceOf(ProjectKnowledgeConflictException::class.java) }

        assertThat(approvalVersion()).isEqualTo(before)
        assertThat(list(f.userId, f.workspaceId, f.projectId, false, null, 10).decisions.map { it.content })
            .containsExactly("먼저 고침")
    }

    @Test
    fun `끝낸 결정에 걸린 관계는 유효하지 않고 상세에서 상대 항목과 함께 보인다`() {
        val approval = fixtures.meetingApproval(f, fixtures.note(f.project, "다음 회의"), approvalVersion = 2)
        val made = make("직접 결정").decisionId
        fixtures.knowledgeRelation(
            f.projectId,
            approval.id,
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, issue),
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, made),
        )
        assertThat(detail(made).relations.single().current).isTrue()

        end(EndProjectDecisionCommand(ref(made, 1), "끝"))

        assertThat(detail(made).relations).singleElement().satisfies({
            assertThat(it.itemContent).isEqualTo("쟁점")
            assertThat(it.current).isFalse()
        })
    }

    @Test
    fun `결정이 아닌 항목과 남의 프로젝트는 찾지 못하고 멤버가 아니면 거절한다`() {
        assertThatThrownBy { detail(issue) }.isInstanceOf(ProjectKnowledgeItemNotFoundException::class.java)
        assertThatThrownBy { update(UpdateProjectDecisionCommand(ref(issue, 1), "바꿈")) }
            .isInstanceOf(ProjectKnowledgeItemNotFoundException::class.java)
        val other = fixtures.memberWithNote()
        assertThatThrownBy { get(other.userId, other.workspaceId, other.projectId, meeting) }
            .isInstanceOf(ProjectKnowledgeItemNotFoundException::class.java)
        assertThatThrownBy { list(other.userId, f.workspaceId, f.projectId, true, null, 10) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    private fun make(content: String): ProjectDecisionResult =
        create(CreateProjectDecisionCommand(f.userId, f.workspaceId, f.projectId, content))

    private fun ref(id: String, revision: Long) = ProjectDecisionRef(f.userId, f.workspaceId, f.projectId, id, revision)

    private fun detail(id: String) = get(f.userId, f.workspaceId, f.projectId, id)

    private fun history(id: String) = revisions(f.userId, f.workspaceId, f.projectId, id)
        .map { Triple(it.revision, it.content, it.changedBy) }

    private fun internal() = internalList(
        f.userId,
        f.workspaceId,
        f.projectId,
        ProjectKnowledgeListQuery(kind = ProposalKind.DECISION),
    ).page.items

    private fun approvalVersion() = requireNotNull(projects.findById(f.projectId)).approvalVersion
}
