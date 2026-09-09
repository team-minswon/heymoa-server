package com.heymoa.support.fixture

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.persistence.MeetingAnalysisRequestJpaRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.application.ApprovedKnowledgeRepository
import com.heymoa.project.domain.ApprovedKnowledgeItem
import com.heymoa.project.domain.ApprovedKnowledgeRelation
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.MeetingApprovalJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * 통합·API 테스트가 공유하는 엔티티 저장 fixture.
 *
 * 이전에는 `workspace → user → member → project → note` 5단 체인이 **8개 파일에 바이트 단위로
 * 같은 본문**으로 복붙되어 있었고, 멤버 없는 3단 체인은 19개 파일에 `saveNoteFixture`/`saveNote`/
 * `saveNoteId`/인라인으로 이름만 다르게 흩어져 있었다. 차이(`"출시"` vs `"프로젝트"`,
 * `saveAndFlush` vs `save`)는 **어느 테스트도 단언하지 않았다.**
 *
 * ## 조각을 먼저, 조합은 나중에
 *
 * [workspace]·[user]·[member]·[project]·[note]가 조각이고 [memberWithNote]·[noteOnly]가 조합이다.
 * **조합만 두지 않는 이유**가 있다 — 멤버십을 아예 보지 않는 대상을 검증하는 테스트는
 * `WorkspaceMember`를 만들지 않는다. 공용 fixture가 항상 전부 만들면 그 테스트에 없어도 되는
 * insert가 붙는다. 필요한 것만 골라 쓸 수 있어야 한다.
 *
 * 이메일은 매번 새 UUID다 — `users.email`이 유니크라 같은 값을 두 번 쓰면 두 번째 저장이 깨진다.
 */
@Component
class Fixtures(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val meetingAnalysisRequestJpaRepository: MeetingAnalysisRequestJpaRepository,
    private val meetingApprovalJpaRepository: MeetingApprovalJpaRepository,
    private val approvedKnowledgeRepository: ApprovedKnowledgeRepository,
) {
    // ── 조각 ──────────────────────────────────────────────

    fun workspace(name: String = "제품팀", description: String? = null): Workspace =
        workspaceJpaRepository.saveAndFlush(Workspace.create(name, description))

    fun user(name: String = "테스트", email: String = uniqueEmail()): User =
        userJpaRepository.saveAndFlush(User(name, email, null))

    fun member(
        workspace: Workspace,
        user: User,
        role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER,
    ): WorkspaceMember = workspaceMemberJpaRepository.saveAndFlush(
        WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), role),
    )

    fun project(workspace: Workspace, name: String = "출시"): Project =
        projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), name))

    fun note(project: Project, title: String = "회의"): Note =
        noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), title))

    /**
     * 회의 분석 요청 하나. 요청 본문은 [MeetingAnalysisRequestReader] 가, callback 은 [MeetingAnalysisResponseReader] 가
     * 읽을 최소 모양이다. `callback = false` 면 종결 전 요청이다. RELATIONS 만 [relations] 로 바꿀 수 있다.
     */
    fun meetingAnalysis(
        note: Note,
        userId: String,
        reviewRevision: Long? = null,
        relations: MeetingRegionStatus = MeetingRegionStatus.SUCCEEDED,
        callback: Boolean = true,
    ): MeetingAnalysisRequest {
        val noteId = requireNotNull(note.id)
        val requestId = TSID.Factory.getTsid().toString()
        val review =
            reviewRevision?.let { """"reviewSnapshot":{"id":"${TSID.Factory.getTsid()}","revision":$it,"items":[]},""" }
                ?: ""
        val body = """{"requestId":"$requestId","previousRunId":null,"requestedRegions":["RELATIONS","EVALUATION"],""" +
            """"inputs":{"noteId":"$noteId","projectId":"${note.projectId}",$review"proposals":[],"utterances":[]}}"""
        val relationsRegion = if (relations == MeetingRegionStatus.SUCCEEDED) {
            """{"region":"RELATIONS","status":"SUCCEEDED","resultVersion":"${TSID.Factory.getTsid()}"}"""
        } else {
            """{"region":"RELATIONS","status":"FAILED","error":{"code":"MODEL","message":"fixture"}}"""
        }
        val runId = TSID.Factory.getTsid().toString()
        val receipt =
            """{"requestId":"$requestId","runId":"$runId","noteId":"$noteId","projectId":"${note.projectId}",""" +
                """"inputVersion":"fixture-input","previousRunId":null,"status":"TERMINAL",""" +
                """"requestedRegions":["RELATIONS","EVALUATION"],"regions":[$relationsRegion,""" +
                """{"region":"EVALUATION","status":"SUCCEEDED","resultVersion":"${TSID.Factory.getTsid()}"}],"retainedResults":[]}"""
        val request = MeetingAnalysisRequest.create(requestId, noteId, userId, "{}", body)
        if (callback) {
            request.bindExecution(runId, "fixture-input")
            request.storeCallback(receipt)
        }
        return meetingAnalysisRequestJpaRepository.saveAndFlush(request)
    }

    /** 회의 하나의 승인 기록. 회의당 승인은 하나이므로 그 회의를 직접 승인하는 테스트는 [note] 를 따로 준다. */
    fun meetingApproval(
        f: MemberWithNote,
        note: Note = f.note,
        approvalVersion: Long = 1,
        requestBody: String = "{}",
    ): MeetingApproval = meetingApprovalJpaRepository.saveAndFlush(
        MeetingApproval.create(
            TSID.Factory.getTsid().toString(),
            f.projectId,
            requireNotNull(note.id),
            f.userId,
            requestBody,
            approvalVersion,
        ),
    )

    /**
     * 승인 항목 둘을 잇는 관계. 판은 둘 다 1 이다 — 관계 자체를 보는 검사는 항목 판을 안 읽는다.
     * 판이 걸린 검사는 [ApprovedKnowledgeRelation.create] 를 직접 부른다.
     */
    fun approvedRelation(
        projectId: String,
        approvalId: String,
        source: ApprovedKnowledgeItem,
        target: ApprovedKnowledgeItem,
        kind: String = "CAUSES",
    ): ApprovedKnowledgeRelation = approvedKnowledgeRepository.saveRelation(
        ApprovedKnowledgeRelation.create(
            projectId,
            approvalId,
            KnowledgeReference(requireNotNull(source.id), 1),
            KnowledgeReference(requireNotNull(target.id), 1),
            kind,
            "관계 이름",
            1,
            "관계 이유",
        ),
    )

    // ── 조합 ──────────────────────────────────────────────

    /** `workspace → user → member → project → note`. 엔티티를 그대로 주므로 도메인 메서드를 바로 부를 수 있다. */
    fun memberWithNote(role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER, title: String = "회의"): MemberWithNote {
        val workspace = workspace()
        val user = user()
        member(workspace, user, role)
        val project = project(workspace)
        return MemberWithNote(workspace, user, project, note(project, title))
    }

    /** 멤버 없이 `workspace → project → note`. 접근 권한을 보지 않는 테스트가 쓴다. */
    fun noteOnly(title: String = "회의"): Note = note(project(workspace()), title)

    /** 기존 워크스페이스에 멤버를 하나 더 넣는다. */
    fun addMember(
        workspace: Workspace,
        name: String = "테스트2",
        role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER,
    ): User = user(name).also { member(workspace, it, role) }

    private fun uniqueEmail(): String = "${UUID.randomUUID()}@example.com"
}

/**
 * [Fixtures.memberWithNote]의 결과.
 *
 * 엔티티와 ID를 함께 노출한다 — 도메인 메서드(`note.startMeetingBy(...)`)를 부르려면 엔티티가,
 * 서비스 호출에는 ID가 필요하다. 예전 `MemberFixture`가 ID만 줘서 8개 파일이 각자 엔티티 버전을
 * 복붙했던 것이 이 타입이 생긴 이유다.
 */
data class MemberWithNote(val workspace: Workspace, val user: User, val project: Project, val note: Note) {
    val workspaceId: String get() = requireNotNull(workspace.id)
    val userId: String get() = requireNotNull(user.id)
    val projectId: String get() = requireNotNull(project.id)
    val noteId: String get() = requireNotNull(note.id)
}
