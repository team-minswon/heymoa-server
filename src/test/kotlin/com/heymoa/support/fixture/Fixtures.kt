package com.heymoa.support.fixture

import com.heymoa.agentchat.application.StartAgentChatTurnHandler
import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.analysis.application.CreateMeetingReviewHandler
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.infra.persistence.MeetingAnalysisRequestJpaRepository
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.project.infra.persistence.MeetingApprovalJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.dto.ProposalRevisionProjection
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.InvitationTokenCodec
import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * 통합·API 테스트가 공유하는 엔티티 저장 fixture.
 *
 * ## 조각과 조합은 이름으로 갈린다
 *
 * **조각은 행 하나를 만들고 엔티티 이름을 단수로 쓴다** — [workspace]·[user]·[member]·[project]·
 * [note]·[session]. 인자는 자기가 못 만드는 전제(부모 FK)와 검사가 값을 단언하는 축뿐이다.
 *
 * **조합은 행 여럿을 만들고 그 여럿이 이루는 상태를 이름으로 쓴다** — [memberWithNote]·[noteOnly]·
 * [addMember]. 이름만 보고 insert 가 몇 줄인지 알 수 있어야 한다.
 *
 * 여기에 목록을 다시 적지 않는다. **시그니처가 원본이다** — 예전 목록은 두 번 낡았다.
 *
 * **조합만 두지 않는 이유**가 있다 — 멤버십을 아예 보지 않는 대상을 검증하는 테스트는
 * `WorkspaceMember`를 만들지 않는다. 공용 fixture가 항상 전부 만들면 그 테스트에 없어도 되는
 * insert가 붙는다. 조합이 안 맞으면 조각을 조립한다.
 *
 * ## 기본값에 묻어도 되는 축
 *
 * 값을 단언하는 자리는 **호출부에 값을 쓴다.** 단언은 없지만 대상 코드가 그 열을 읽는다면 인자로
 * 연다 — 읽는 주체를 찾고 이 검사가 그 주체를 부르는지 본다. 둘 다 아닐 때만 기본값에 묻고,
 * **왜 안 읽히는지를 그 함수 KDoc 에 한 줄 남긴다.**
 *
 * 그 한 줄을 못 쓰겠으면 「안 읽힌다」를 확인하지 못한 것이므로 기본값을 만들지 않는다. 기본값이
 * 늘수록 「이 검사가 무엇을 전제하나」가 안 보이고, 그 손실을 갚는 것은 그 한 줄뿐이다.
 *
 * **반대 방향도 있다** — 기본값을 단언에 쓰면 그 값이 계약이 된다. 이름 정렬을 보는 검사가
 * [user] 기본값을 단언에 실어, 기본값 한 글자가 관계없는 검사를 깨뜨릴 수 있는 상태였다.
 * 값이 주제면 그 값을 검사 쪽에서 준다.
 *
 * 이메일은 매번 새 UUID다 — `users.email`이 유니크라 같은 값을 두 번 쓰면 두 번째 저장이 깨진다.
 *
 * ## 언제 이 파일을 가르나
 *
 * **줄 수도 주입 개수도 기준이 아니다.** 싱글턴 하나라 실행 비용이 0이고, 안 쓰는 함수는 안 읽힌다.
 * 도메인별로 가르면 오히려 는다 — 새 조각은 여기서는 이 파일 한 곳이지만, 갈라 두면 **그 조각을
 * 쓰는 검사마다 생성자 인자가 하나씩** 붙는다.
 *
 * 가를 조건은 하나다 — **프로덕션 유스케이스 핸들러를 셋 이상 주입받게 될 때.** 그때는 「저장
 * fixture」가 아니라 「흐름 fixture」가 된 것이고, 검사의 전제가 프로덕션 조율 코드 셋에 매달린다.
 *
 * 지금은 **둘**이다 — [CreateMeetingReviewHandler] 와 [StartAgentChatTurnHandler]. 둘 다 자기
 * 이름의 IT 가 따로 있어서 그 전제를 지킨다. `InvitationTokenCodec` 은 DB 도 협력자도 없는 순수
 * 함수라 여기 안 센다.
 */
@Component
class Fixtures(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val startAgentChatTurn: StartAgentChatTurnHandler,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val meetingAnalysisRequestJpaRepository: MeetingAnalysisRequestJpaRepository,
    private val meetingApprovalJpaRepository: MeetingApprovalJpaRepository,
    private val meetingReviewRepository: MeetingReviewRepository,
    private val createMeetingReview: CreateMeetingReviewHandler,
    private val transactionManager: PlatformTransactionManager,
    private val projectKnowledgeRepository: ProjectKnowledgeRepository,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val transcriptSegmentRepository: TranscriptSegmentRepository,
    private val applyTranscriptAnalysisRun: ApplyTranscriptAnalysisRunService,
    private val proposalViewerQueryDao: ProposalViewerQueryDao,
    private val toolApprovals: ToolApprovalRepository,
    private val noteParticipants: NoteParticipantRepository,
    private val speakerAssignments: SpeakerAssignmentRepository,
) {
    // ── 조각 ──────────────────────────────────────────────

    fun workspace(name: String = "제품팀", description: String? = null): Workspace =
        workspaceJpaRepository.saveAndFlush(Workspace.create(name, description))

    fun user(name: String = "테스트", email: String = uniqueEmail(), image: String? = null): User =
        userJpaRepository.saveAndFlush(User(name, email, image))

    fun member(
        workspace: Workspace,
        user: User,
        role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER,
    ): WorkspaceMember = workspaceMemberJpaRepository.saveAndFlush(
        WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), role),
    )

    /** 토큰 값은 암호문 자리에 아무 문자열이나 둔다 — 읽는 검사는 행이 있는지만 본다. */
    fun toolConnection(
        workspace: Workspace,
        connectedBy: User,
        provider: ToolProvider = ToolProvider.LINEAR,
    ): ToolConnection = toolConnectionJpaRepository.saveAndFlush(
        ToolConnection.create(
            requireNotNull(workspace.id),
            provider,
            requireNotNull(connectedBy.id),
            "enc-access",
            "enc-refresh",
            null,
            "read",
        ),
    )

    fun project(workspace: Workspace, name: String = "출시"): Project =
        projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), name))

    /**
     * 설명을 붙여 설명 판을 하나 올립니다. `UpdateProjectService` 로 같은 전제를 만들면 개념 요약 계기가 같이 돌아,
     * 요약 요청 행과 heymoa-ai 왕복이 검사와 경쟁합니다.
     */
    fun description(projectId: String, description: String = "저장한 설명"): Project = projectJpaRepository.saveAndFlush(
        projectJpaRepository.findById(projectId).orElseThrow().apply { update(name, description) },
    )

    fun note(project: Project, title: String = "회의"): Note =
        noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), title))

    /**
     * 개인 대화 하나입니다.
     *
     * 제목 기본값이 `null` 인 이유는 **첫 질문이 채우는 자리**라서입니다 — `AgentChat.create` 가
     * 빈 제목을 `DEFAULT_TITLE` 로 정규화합니다. 제목이 단언 대상인 자리만 값을 줍니다.
     */
    fun agentChat(userId: String, workspaceId: String, title: String? = null): AgentChat =
        agentChatJpaRepository.saveAndFlush(AgentChat.create(userId, workspaceId, title))

    /**
     * PENDING 초대 하나입니다.
     *
     * **「이미 만료된 초대」는 [expiresAt] 을 과거로 줘서 만듭니다.** `expires_at` 이
     * `updatable = false` 라 저장한 뒤에는 SQL 말고 길이 없고, 실제로 같은 `UPDATE` 문이 세
     * 파일에 한 글자도 안 다르게 복붙돼 있었습니다.
     *
     * [inviteeEmail] 기본값이 매번 새 UUID 인 이유는
     * `uk_workspace_invitations_pending (workspace_id, invitee_email) WHERE status = 'PENDING'`
     * 입니다 — 같은 워크스페이스에 같은 주소로 PENDING 을 둘 만들 수 없습니다. 주소를 단언하거나
     * 그 값으로 조회하는 자리만 값을 줍니다.
     */
    fun invitation(
        workspace: Workspace,
        inviterId: String,
        inviteeId: String? = null,
        inviteeEmail: String = uniqueEmail(),
        role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER,
        expiresAt: Instant = Instant.now().plus(Duration.ofDays(1)),
    ): WorkspaceInvitation = workspaceInvitationRepository.save(
        WorkspaceInvitation.create(
            workspaceId = requireNotNull(workspace.id),
            inviterUserId = inviterId,
            inviteeUserId = inviteeId,
            inviteeEmail = inviteeEmail,
            tokenDigest = invitationTokenCodec.issue().digest,
            expiresAt = expiresAt,
            role = role,
        ),
    )

    /**
     * 발화의 FK 부모가 될 READY 세션 하나입니다. 분석·지식·검토 검사는 세션 자체를 안 보지만
     * 발화가 실제 행을 요구합니다.
     *
     * **노트당 한 번만 부를 수 있습니다** — `uk_transcription_sessions_note_open`
     * (`V1__init.sql:123`)이 READY·ACTIVE 세션을 노트당 하나로 묶습니다. 회의를 이미 시작한
     * 노트에도 못 씁니다.
     *
     * 만료와 시작을 인자로 열지 않습니다. 그 둘이 판정을 가르는 자리는 **값 자체가 단언**이라
     * `TranscriptionSession.create` 를 직접 씁니다 — 여기 기본값으로 묻으면 무엇을 전제하는지가
     * 호출부에서 사라집니다.
     */
    fun session(noteId: String): TranscriptionSession = transcriptionSessionJpaRepository.saveAndFlush(
        TranscriptionSession.create(noteId, null, Instant.now().plusSeconds(600)),
    )

    /**
     * 노트에 실시간 맥락 적용 한 번으로 명제를 판 1 로 만듭니다. 모두 발화 하나(1번 줄)를 인용하고
     * [session] 을 쓰므로 노트마다 한 번만 부를 수 있습니다. 준 순서대로 돌려줍니다.
     */
    fun proposals(noteId: String, vararg items: Pair<ProposalKind, String>): List<ProposalRevisionProjection> {
        val segment = TranscriptSegment.create(requireNotNull(session(noteId).id), noteId, 1, "발언", 0, 1_000)
        val segmentId = requireNotNull(transcriptSegmentRepository.save(segment).id)
        val deltas = items.map { (kind, content) ->
            val citation = Citation(segmentId, CitationRole.SUPPORTS, "{}")
            ProposalDelta(CreateOperation, null, kind, content, emptyList(), listOf(citation), "{}", "{}")
        }
        applyTranscriptAnalysisRun(
            ApplyTranscriptAnalysisRunCommand(noteId, TSID.Factory.getTsid().toString(), 1, 1, deltas, emptyList()),
        )
        val byContent = proposalViewerQueryDao.findAllByNoteId(noteId).proposals.associateBy { it.content }
        return items.map { byContent.getValue(it.second) }
    }

    // 분석 성공 콜백이 만드는 검토본 1판을 그 노트의 원장 명제로 만듭니다. 이미 있으면 그대로입니다.
    fun meetingReview(noteId: String): MeetingReviewSnapshot =
        requireNotNull(TransactionTemplate(transactionManager).execute { createMeetingReview.ensure(noteId) })

    /**
     * 회의 분석 요청 하나. 요청 본문은 [MeetingAnalysisRequestReader] 가, callback 은 [MeetingAnalysisResponseReader] 가
     * 읽을 최소 모양이다. `callback = false` 면 종결 전 요청이다. RELATIONS 는 [relations] 로, SUMMARY 는 [summary] 로 상태를
     * 바꿀 수 있고, [summary] 가 null 이면 SUMMARY 를 요청하지 않은 것이다.
     */
    fun meetingAnalysis(
        note: Note,
        userId: String,
        relations: MeetingRegionStatus = MeetingRegionStatus.SUCCEEDED,
        callback: Boolean = true,
        relationsResult: String? = null,
        summaryResult: String? = null,
        summary: MeetingRegionStatus? = summaryResult?.let { MeetingRegionStatus.SUCCEEDED },
    ): MeetingAnalysisRequest {
        val noteId = requireNotNull(note.id)
        val requestId = TSID.Factory.getTsid().toString()
        val requested = listOfNotNull(
            MeetingAnalysisRegion.RELATIONS,
            MeetingAnalysisRegion.EVALUATION,
            summary?.let { MeetingAnalysisRegion.SUMMARY },
        )
        val regions = requested.joinToString(",", "[", "]") { "\"${it.name}\"" }
        val summaryRegion = when (summary) {
            null -> ""

            MeetingRegionStatus.SUCCEEDED ->
                """,{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"${TSID.Factory.getTsid()}",""" +
                    """"result":${requireNotNull(summaryResult)}}"""

            else -> """,{"region":"SUMMARY","status":"FAILED","error":{"code":"MODEL","message":"fixture"}}"""
        }
        val body = """{"requestId":"$requestId","requestedRegions":$regions,""" +
            """"inputs":{"noteId":"$noteId","projectId":"${note.projectId}","proposals":[],"utterances":[]}}"""
        val relationsRegion = if (relations == MeetingRegionStatus.SUCCEEDED) {
            """{"region":"RELATIONS","status":"SUCCEEDED","resultVersion":"${TSID.Factory.getTsid()}"""" +
                (relationsResult?.let { ""","result":$it""" } ?: "") + "}"
        } else {
            """{"region":"RELATIONS","status":"FAILED","error":{"code":"MODEL","message":"fixture"}}"""
        }
        val runId = TSID.Factory.getTsid().toString()
        val receipt =
            """{"requestId":"$requestId","runId":"$runId","noteId":"$noteId","projectId":"${note.projectId}",""" +
                """"inputVersion":"fixture-input","status":"TERMINAL",""" +
                """"requestedRegions":$regions,"regions":[$relationsRegion,""" +
                """{"region":"EVALUATION","status":"SUCCEEDED","resultVersion":"${TSID.Factory.getTsid()}"}$summaryRegion]}"""
        val request = MeetingAnalysisRequest.create(requestId, noteId, userId, body, requested)
        if (callback) {
            request.bindExecution(runId, "fixture-input")
            request.storeCallback(receipt, Instant.now())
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
     * 확정된 검토본 하나와 그 포함 항목들. 할 일이 아닌 항목이 그대로 프로젝트 지식 노드가 된다.
     * 회의당 확정은 하나이므로 노드를 여러 회의에 두려면 [note] 를 따로 준다. 인용은 없다.
     */
    fun approvedNodes(
        f: MemberWithNote,
        vararg items: Pair<ProposalKind, String>,
        note: Note = f.note,
        approval: MeetingApproval = meetingApproval(f, note),
    ): List<KnowledgeReference> {
        val reviewItems = items.map { (kind, content) ->
            MeetingReviewItem(TSID.Factory.getTsid().toString(), 1, kind, content, true, emptyList(), null, null)
        }
        val review = MeetingReview.create(requireNotNull(note.id), reviewItems)
        review.approve(approval.id)
        meetingReviewRepository.save(review)
        return reviewItems.map { KnowledgeReference(it.itemId, it.revision) }
    }

    /**
     * 프로젝트 할 일 하나입니다. 판 1 이력도 함께 남깁니다. 확정 기록이 없으면 사람이 만든 할 일입니다. 프로젝트 승인 판은
     * 올리지 않으므로 [approvalVersion] 은 변경분 조회를 보는 검사만 값을 줍니다.
     */
    fun task(
        projectId: String,
        content: String = "할 일",
        taskStatus: KnowledgeTaskStatus = KnowledgeTaskStatus.OPEN,
        approvalId: String? = null,
        changedBy: String = io.hypersistence.tsid.TSID.Factory.getTsid().toString(),
        assignee: com.heymoa.analysis.domain.Assignee? = null,
        approvalVersion: Long = 1,
        due: java.time.LocalDate? = null,
    ): ProjectTask {
        val task = projectKnowledgeRepository.saveTask(
            ProjectTask.create(projectId, content, taskStatus, assignee, due),
        )
        val revision = approvalId?.let { ProjectTaskRevision.byApproval(task, it, approvalVersion) }
            ?: ProjectTaskRevision.byMember(task, changedBy, approvalVersion)
        projectKnowledgeRepository.saveTaskRevision(revision)
        return task
    }

    /** 두 끝점을 잇는 관계. 끝점 판은 조회가 채우므로 여기서는 종류와 ID 만 준다. */
    fun knowledgeRelation(
        projectId: String,
        approvalId: String,
        source: KnowledgeEndpoint,
        target: KnowledgeEndpoint,
        kind: String = "CAUSES",
    ): KnowledgeRelation = projectKnowledgeRepository.saveRelation(
        KnowledgeRelation.create(projectId, approvalId, source, target, kind, "관계 이름", 1, "관계 이유"),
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
    fun noteOnly(): Note = note(project(workspace()))

    /** 멤버 없이 `workspace → project → task`. 요청자가 손댈 수 없는 남의 워크스페이스 할 일이다. */
    fun foreignTask(content: String = "남의 할 일"): ProjectTask =
        task(requireNotNull(project(workspace("남의 팀")).id), content)

    /**
     * 대화 하나와 그 위에 선 턴 하나. 턴 행과 질문(USER) 행을 [StartAgentChatTurnHandler] 가
     * **한 트랜잭션으로** 넣습니다 — 손으로 만들면 「시작된 턴」의 정의가 두 벌이 됩니다.
     *
     * **`StartAgentChatTurnHandlerIT` 와 `AgentChatTurnConcurrencyIT` 는 이것을 쓰지 않습니다** —
     * 그 핸들러가 그 두 파일의 검증 대상이라, 전제로 쓰면 거울이 됩니다. 반대로 그 IT 가 있어서
     * 나머지가 이 조합에 기대도 됩니다.
     *
     * 한 대화에 턴을 둘 세우려면 앞 턴이 먼저 굳어 있어야 합니다 —
     * `AgentChatTurnCreationHandler` 가 살아 있는 턴을 거부합니다. 그 자리는 이 조합이 아니라
     * 핸들러를 직접 부르십시오.
     *
     * [card] 를 주면 그 턴에 그 노트(`NOTE`)나 프로젝트(`PROJECT`) 카드 하나를 붙인다 — 에이전트 경로의 범위 경계다.
     */
    fun liveTurn(message: String = "질문", card: ScopeRefKind? = null): LiveTurn {
        val f = memberWithNote()
        val chatId = requireNotNull(agentChat(f.userId, f.workspaceId).id)
        val scope = when (card) {
            null -> emptyList()
            ScopeRefKind.NOTE -> listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId))
            ScopeRefKind.PROJECT -> listOf(ScopeRef(ScopeRefKind.PROJECT, f.projectId))
        }
        return LiveTurn(f, chatId, startAgentChatTurn.start(f.userId, chatId, message, scope))
    }

    /**
     * `전사 세션 → 그 라벨의 발화 하나 → 노트 주인의 참여 기록 → 라벨 지정`. 그 노트의 회의 라벨 [label] 이 노트 주인 한 사람으로
     * 풀리는 상태를 만들고 그 라벨 담당을 돌려줍니다. [session] 을 쓰므로 노트마다 한 번만 부를 수 있습니다.
     */
    fun speakerLabelResolvedTo(f: MemberWithNote, label: String = "S1"): Assignee {
        val session = requireNotNull(session(f.noteId).id)
        transcriptSegmentRepository.save(
            TranscriptSegment.create(session, f.noteId, 1, "발언", 0, 99).apply { assignSpeaker(label) },
        )
        val participant = noteParticipants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId))).single()
        speakerAssignments.save(SpeakerAssignment.create(f.noteId, label, participant.id, f.userId))
        return Assignee.speaker(f.noteId, label)
    }

    /**
     * 그 턴의 주인이 [operation] 도구 호출에 고른 승인입니다. web 의 승인 요청이 claim 한 순간(`RESOLVING` + decision)이고,
     * 승인 하나가 쓰기 하나이므로 쓰기마다 새로 만듭니다. 도구 인자는 쓰기 가드가 안 읽어 비워 둡니다.
     */
    fun toolApproval(t: LiveTurn, operation: AgentWriteOperation, decision: String = "APPROVED"): String {
        val id = TSID.Factory.getTsid().toString()
        toolApprovals.insertIfAbsent(
            ToolApproval.create(id, t.chatId, t.turnId, t.userId, operation.toolName, null, null),
        )
        toolApprovals.claimForResolution(id, decision)
        return id
    }

    /**
     * `workspace → ADMIN 관리자 → 멤버 아닌 피초대자 → PENDING 초대`. 수락·거절·취소가 같이 씁니다.
     *
     * 거절은 관리자의 멤버 행을 안 보지만 그래도 만듭니다 — 취소가 `requireAdmin` 을 지나고,
     * 셋이 같은 전제를 쓰는 값이 그 insert 하나보다 큽니다. 다른 역할이나 다른 주소가 필요하면
     * [invitation] 을 조립하십시오.
     */
    fun pendingInvitation(expiresAt: Instant = Instant.now().plus(Duration.ofDays(1))): InvitedWorkspace {
        val workspace = workspace("초대하는팀")
        val admin = addMember(workspace, "관리자", WorkspaceMemberRole.ADMIN)
        val invitee = user("피초대자")
        return InvitedWorkspace(
            workspace,
            admin,
            invitee,
            invitation(workspace, requireNotNull(admin.id), requireNotNull(invitee.id), expiresAt = expiresAt),
        )
    }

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
data class LiveTurn(val f: MemberWithNote, val chatId: String, val turnId: String) {
    val userId: String get() = f.userId
    val workspaceId: String get() = f.workspaceId
}

data class InvitedWorkspace(
    val workspace: Workspace,
    val admin: User,
    val invitee: User,
    val invitation: WorkspaceInvitation,
) {
    val workspaceId: String get() = requireNotNull(workspace.id)
    val adminId: String get() = requireNotNull(admin.id)
    val inviteeId: String get() = requireNotNull(invitee.id)
    val invitationId: String get() = requireNotNull(invitation.id)
}

data class MemberWithNote(val workspace: Workspace, val user: User, val project: Project, val note: Note) {
    val workspaceId: String get() = requireNotNull(workspace.id)
    val userId: String get() = requireNotNull(user.id)
    val projectId: String get() = requireNotNull(project.id)
    val noteId: String get() = requireNotNull(note.id)
}
