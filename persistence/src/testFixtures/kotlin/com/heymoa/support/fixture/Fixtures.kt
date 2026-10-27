package com.heymoa.support.fixture

import com.heymoa.agentchat.application.StartAgentChatTurnHandler
import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.agentdelegation.application.AgentCredentialRepository
import com.heymoa.agentdelegation.application.AgentDelegationRepository
import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.analysis.application.CreateMeetingReviewHandler
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.DiarizationTurnRepository
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.integration.application.ToolConnectionRepository
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.notification.application.NotificationRepository
import com.heymoa.notification.domain.Notification
import com.heymoa.project.application.MeetingApprovalRepository
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.project.infra.persistence.ProjectTaskRevisionJpaRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.shared.application.dto.ProposalRevisionProjection
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.InvitationTokenCodec
import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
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
    private val workspaceStore: WorkspaceStore,
    private val userStore: UserStore,
    private val workspaceMemberStore: WorkspaceMemberStore,
    private val projectStore: ProjectStore,
    private val noteStore: NoteStore,
    private val agentChatStore: AgentChatStore,
    private val startAgentChatTurn: StartAgentChatTurnHandler,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val transcriptionSessionJpaRepository: TranscriptionSessionStore,
    private val meetingAnalysisRequestRepository: MeetingAnalysisRequestRepository,
    private val meetingApprovalRepository: MeetingApprovalRepository,
    private val meetingReviewRepository: MeetingReviewRepository,
    private val createMeetingReview: CreateMeetingReviewHandler,
    private val transactionManager: PlatformTransactionManager,
    private val projectKnowledgeRepository: ProjectKnowledgeRepository,
    private val toolConnectionRepository: ToolConnectionRepository,
    private val transcriptSegmentRepository: TranscriptSegmentRepository,
    private val applyTranscriptAnalysisRun: ApplyTranscriptAnalysisRunService,
    private val proposalViewerQueryDao: ProposalViewerQueryDao,
    private val agentDelegationRepository: AgentDelegationRepository,
    private val agentCredentialRepository: AgentCredentialRepository,
    private val noteParticipants: NoteParticipantRepository,
    private val speakerAssignments: SpeakerAssignmentRepository,
    private val toolApprovals: ToolApprovalRepository,
    private val diarizationJobs: DiarizationJobRepository,
    private val diarizationTurns: DiarizationTurnRepository,
    private val notifications: NotificationRepository,
    private val taskRevisions: ProjectTaskRevisionJpaRepository,
) {
    // ── 조각 ──────────────────────────────────────────────

    fun workspace(name: String = "제품팀", description: String? = null, agentAccessAllowed: Boolean = true): Workspace =
        workspaceStore.saveAndFlush(Workspace.create(name, description).apply { changeAgentAccess(agentAccessAllowed) })

    fun user(name: String = "테스트", email: String = uniqueEmail(), image: String? = null): User =
        userStore.saveAndFlush(User.create(name, email, image))

    fun member(
        workspace: Workspace,
        user: User,
        role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER,
        displayName: String? = null,
    ): WorkspaceMember = workspaceMemberStore.saveAndFlush(
        WorkspaceMember.create(requireNotNull(workspace.id), requireNotNull(user.id), role).apply {
            rename(displayName)
        },
    )

    /** 토큰 값은 암호문 자리에 아무 문자열이나 둔다 — 읽는 검사는 행이 있는지만 본다. */
    fun toolConnection(
        workspace: Workspace,
        connectedBy: User,
        provider: ToolProvider = ToolProvider.LINEAR,
    ): ToolConnection = toolConnectionRepository.save(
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
        projectStore.saveAndFlush(Project.create(requireNotNull(workspace.id), name))

    /**
     * 설명을 붙여 설명 판을 하나 올립니다. `UpdateProjectService` 로 같은 전제를 만들면 개념 요약 계기가 같이 돌아,
     * 요약 요청 행과 heymoa-ai 왕복이 검사와 경쟁합니다.
     */
    fun description(projectId: String, description: String = "저장한 설명"): Project = projectStore.saveAndFlush(
        requireNotNull(projectStore.findById(projectId)).apply { update(name, description) },
    )

    /** 프로젝트 승인 판을 하나 올립니다. 프로젝트 행을 잠그므로 트랜잭션 안에서 부릅니다. */
    fun advanceApproval(projectId: String, workspaceId: String): Project =
        projectStore.advanceApproval(projectId, workspaceId)

    fun note(project: Project, title: String = "회의"): Note =
        noteStore.saveAndFlush(Note.create(requireNotNull(project.id), title))

    /** 시작·종료 상태만 사용하는 끝난 회의입니다. 제목이 검증 대상이면 직접 지정합니다. */
    fun endedNote(project: Project, userId: String, title: String = "회의"): Note = noteStore.saveAndFlush(
        note(project, title).apply {
            startMeetingBy(userId)
            endMeeting(Instant.now())
        },
    )

    /**
     * 개인 대화 하나입니다.
     *
     * 제목 기본값이 `null` 인 이유는 **첫 질문이 채우는 자리**라서입니다 — `AgentChat.create` 가
     * 빈 제목을 `DEFAULT_TITLE` 로 정규화합니다. 제목이 단언 대상인 자리만 값을 줍니다.
     */
    fun agentChat(userId: String, workspaceId: String, title: String? = null): AgentChat =
        agentChatStore.saveAndFlush(AgentChat.create(userId, workspaceId, title))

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
        schemaVersion: Int? = null,
    ): MeetingAnalysisRequest {
        val noteId = requireNotNull(note.id)
        val requestId = TSID.Factory.getTsid().toString()
        val requested = listOfNotNull(
            MeetingAnalysisRegion.RELATIONS,
            if (schemaVersion == null) MeetingAnalysisRegion.EVALUATION else null,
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
        val version = schemaVersion?.let { "\"schemaVersion\":$it," }.orEmpty()
        val evaluation = if (schemaVersion == null) {
            """,{"region":"EVALUATION","status":"SUCCEEDED","resultVersion":"${TSID.Factory.getTsid()}"}"""
        } else {
            ""
        }
        val receipt =
            """{$version"requestId":"$requestId","runId":"$runId","noteId":"$noteId",""" +
                """"projectId":"${note.projectId}",""" +
                """"inputVersion":"fixture-input","status":"TERMINAL",""" +
                """"requestedRegions":$regions,"regions":[$relationsRegion$evaluation$summaryRegion]}"""
        val request = MeetingAnalysisRequest.create(requestId, noteId, userId, body, requested)
        if (callback) {
            request.bindExecution(runId, "fixture-input")
            request.storeCallback(receipt, Instant.now())
        }
        return meetingAnalysisRequestRepository.save(request)
    }

    /** 판 2 요청과 종결 콜백입니다. 요청 영역과 각 영역 결과를 명시해 새·옛 배정의 공존을 준비합니다. */
    fun meetingAnalysisV2(
        note: Note,
        userId: String,
        requestedRegions: List<MeetingAnalysisRegion>,
        vararg callbackRegions: String,
    ): MeetingAnalysisRequest {
        val noteId = requireNotNull(note.id)
        val requestId = TSID.Factory.getTsid().toString()
        val regions = requestedRegions.joinToString(",", "[", "]") { "\"${it.name}\"" }
        val body = """{"schemaVersion":2,"requestId":"$requestId","requestedRegions":$regions,""" +
            """"inputs":{"noteId":"$noteId","projectId":"${note.projectId}","proposals":[],"utterances":[]}}"""
        val request = MeetingAnalysisRequest.create(requestId, noteId, userId, body, requestedRegions)
        val runId = TSID.Factory.getTsid().toString()
        request.bindExecution(runId, "fixture-input")
        request.storeCallback(
            """{"schemaVersion":2,"runId":"$runId","inputVersion":"fixture-input","status":"TERMINAL",""" +
                """"regions":[${callbackRegions.joinToString(",")}]}""",
            Instant.now(),
        )
        return meetingAnalysisRequestRepository.save(request)
    }

    /** 회의 하나의 승인 기록. 회의당 승인은 하나이므로 그 회의를 직접 승인하는 테스트는 [note] 를 따로 준다. */
    fun meetingApproval(
        f: MemberWithNote,
        note: Note = f.note,
        approvalVersion: Long = 1,
        requestBody: String = "{}",
    ): MeetingApproval = meetingApprovalRepository.save(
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
     * [note] 의 검토본 하나와 [items]. [approved] 면 [approvalVersion] 판의 승인 기록을 남기고 승인한다 — 승인된 검토본의 프로젝트 반영 항목
     * (`isProjectIncluded`)이 그대로 프로젝트 지식 노드로 읽힌다. 할 일 승격은 하지 않는다([approvedTaskItem]).
     * 항목의 포함·반영·인용은 시험이 정한다.
     */
    fun review(
        f: MemberWithNote,
        items: List<MeetingReviewItem>,
        note: Note = f.note,
        approved: Boolean = true,
        approvalVersion: Long = 1,
    ) {
        val review = MeetingReview.create(requireNotNull(note.id), items)
        if (approved) review.approve(meetingApproval(f, note, approvalVersion).id)
        meetingReviewRepository.save(review)
    }

    /**
     * 확정된 검토본 하나와 그 포함 항목들. 할 일이 아닌 항목이 그대로 프로젝트 지식 노드가 된다.
     * 회의당 확정은 하나이므로 노드를 여러 회의에 두려면 [note] 를 따로 준다. 인용은 없다.
     */
    fun approvedNodes(
        f: MemberWithNote,
        vararg items: Pair<ProposalKind, String>,
        note: Note = f.note,
        approval: MeetingApproval = meetingApproval(f, note),
        origins: List<ReviewOriginalProposalRef?> = emptyList(),
    ): List<KnowledgeReference> {
        val reviewItems = items.mapIndexed { index, (kind, content) ->
            MeetingReviewItem(
                TSID.Factory.getTsid().toString(),
                1,
                kind,
                content,
                true,
                emptyList(),
                origins.getOrNull(index),
                null,
                projectSelected = true,
            )
        }
        val review = MeetingReview.create(requireNotNull(note.id), reviewItems)
        review.approve(approval.id)
        meetingReviewRepository.save(review)
        return reviewItems.map { KnowledgeReference(it.itemId, it.revision) }
    }

    /** 확정 때 검토 항목 하나에서 만들어진 할 일 [taskId] 의 검토본을 남긴다. 그 항목의 원래 명제는 [origin] 이다. */
    fun approvedTaskItem(f: MemberWithNote, taskId: String, origin: ReviewOriginalProposalRef?, note: Note = f.note) {
        val item = MeetingReviewItem(
            TSID.Factory.getTsid().toString(),
            1,
            ProposalKind.ACTION_ITEM,
            "할 일",
            true,
            emptyList(),
            origin,
            null,
            projectSelected = true,
        )
        val review = MeetingReview.create(requireNotNull(note.id), listOf(item))
        review.linkTask(item.itemId, taskId, 1)
        review.approve(meetingApproval(f, note).id)
        meetingReviewRepository.save(review)
    }

    /** 프로젝트 노드를 끝낸다. 모델은 변경 감지로 저장되지 않으므로 끝낸 뒤 저장까지 한다. */
    fun endNode(projectId: String, itemId: String, at: Instant, approvalId: String) {
        projectKnowledgeRepository.saveNode(
            requireNotNull(projectKnowledgeRepository.findNode(projectId, itemId)).apply { end(at, approvalId) },
        )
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
        changeSource: ProjectTaskChangeSource = ProjectTaskChangeSource.MEMBER,
        delegationId: String? = null,
    ): ProjectTask {
        val task = projectKnowledgeRepository.saveTask(
            ProjectTask.create(projectId, content, taskStatus, assignee, due),
        )
        val revision = approvalId?.let { ProjectTaskRevision.byApproval(task, it, approvalVersion) }
            ?: ProjectTaskRevision.byChange(changeSource, task, changedBy, approvalVersion, delegationId)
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

    /**
     * `workspace → user → member → project → note`. 엔티티를 그대로 주므로 도메인 메서드를 바로 부를 수 있다.
     * [user] 를 넘기면 그 사용자를 새 워크스페이스의 멤버로 넣습니다(사용자 행은 만들지 않습니다).
     */
    fun memberWithNote(
        role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER,
        title: String = "회의",
        user: User = user(),
    ): MemberWithNote {
        val workspace = workspace()
        member(workspace, user, role)
        val project = project(workspace)
        return MemberWithNote(workspace, user, project, note(project, title))
    }

    /** 멤버 없이 `workspace → project → note`. 접근 권한을 보지 않는 테스트가 쓴다. */
    fun noteOnly(): Note = note(project(workspace()))

    /** 멤버 없이 `workspace → project → task`. 요청자가 손댈 수 없는 남의 워크스페이스 할 일입니다. */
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
     */
    fun liveTurn(message: String = "질문", scope: List<ScopeRef> = emptyList()): LiveTurn {
        val f = memberWithNote()
        val chatId = requireNotNull(agentChat(f.userId, f.workspaceId).id)
        return LiveTurn(f, chatId, startAgentChatTurn.start(f.userId, chatId, message, scope))
    }

    /** [liveTurn] 에 그 노트([ScopeRefKind.NOTE])나 그 프로젝트([ScopeRefKind.PROJECT]) 카드 하나를 붙인 턴. */
    fun liveTurn(card: ScopeRefKind, message: String = "질문"): LiveTurn {
        val f = memberWithNote()
        val chatId = requireNotNull(agentChat(f.userId, f.workspaceId).id)
        val scope = when (card) {
            ScopeRefKind.NOTE -> listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId))
            ScopeRefKind.PROJECT -> listOf(ScopeRef(ScopeRefKind.PROJECT, f.projectId))
        }
        return LiveTurn(f, chatId, startAgentChatTurn.start(f.userId, chatId, message, scope))
    }

    /**
     * 턴 [t] 에서 [operation] 의 도구로 띄운 승인 카드에 사람이 [decision] 으로 답한 상태(`RESOLVING`). 에이전트 쓰기 가드가
     * 읽는 승인입니다. id 는 매번 새로 만듭니다.
     */
    fun toolApproval(
        t: LiveTurn,
        operation: AgentWriteOperation,
        decision: ToolApprovalDecision = ToolApprovalDecision.APPROVED,
    ): String {
        val id = TSID.Factory.getTsid().toString()
        toolApprovals.insertIfAbsent(
            ToolApproval.create(id, t.chatId, t.turnId, t.userId, operation.toolName, null, null),
        )
        toolApprovals.claimForResolution(id, decision)
        return id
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
     * `참여 기록(노트 주인) → 검토 대기 화자 분리 잡 → 라벨마다 화자 구간과 그 라벨의 발화 하나`. 화자를 지정할 수 있는(MAPPED)
     * 회의를 만들고 라벨마다 발화 ID 를 돌려줍니다. [session] 을 쓰므로 노트마다 한 번만 부를 수 있습니다.
     */
    fun diarizedNote(f: MemberWithNote, vararg labels: String): Map<String, String> {
        noteParticipants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId)))
        val job = diarizationJobs.save(
            DiarizationJob.create(f.noteId).apply { awaitReview(DiarizationOutcome.SUCCEEDED) },
        )
        val sessionId = requireNotNull(session(f.noteId).id)
        return labels.withIndex().associate { (index, label) ->
            val startedAt = index * TURN_SPACING_MS
            val endedAt = startedAt + TURN_LENGTH_MS
            diarizationTurns.saveAll(
                listOf(DiarizationTurn.create(requireNotNull(job.id), f.noteId, label, startedAt, endedAt)),
            )
            val segment = TranscriptSegment.create(sessionId, f.noteId, index + 1L, "발언", startedAt, endedAt)
                .apply { assignSpeaker(label) }
            label to requireNotNull(transcriptSegmentRepository.save(segment).id)
        }
    }

    /** 할 일 [taskId] 의 판마다 저장된 변경 경로(`change_source`)를 판 순서로 읽습니다. 조회 API 가 내주지 않는 열입니다. */
    fun changeSources(taskId: String): List<String?> =
        taskRevisions.findAll().filter { it.taskId == taskId }.sortedBy { it.revision }.map { it.changeSource?.name }

    /** 할 일 판마다 남은 위임 id. 외부 에이전트가 만든 판에만 있다(APP-1461). */
    fun revisionDelegations(taskId: String): List<String?> =
        taskRevisions.findAll().filter { it.taskId == taskId }.sortedBy { it.revision }.map { it.delegationId }

    /** `workspace → ADMIN 관리자 → [userId] 에게 보낸 초대 → 그 초대 알림`. 알림이 가리킬 초대를 함께 만듭니다. */
    fun invitationNotification(userId: String): Notification {
        val workspace = workspace("초대하는팀")
        val admin = addMember(workspace, "관리자", WorkspaceMemberRole.ADMIN)
        val invitation = invitation(workspace, requireNotNull(admin.id), userId)
        return notifications.save(Notification.workspaceInvitation(userId, requireNotNull(invitation.id)))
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

    /**
     * OAuth 동의로 만든 위임과 그 자격(APP-886). SAS 인가 기록은 만들지 않는다 — 자격이 가리키는 id 만 받으므로, 인가
     * 기록이 필요한 시험은 [authorizationId] 에 실제 기록의 id 를 넘긴다.
     */
    fun oauthDelegation(
        userId: String,
        workspaceId: String,
        name: String = "Claude Code",
        registeredClientId: String = UUID.randomUUID().toString(),
        authorizationId: String = UUID.randomUUID().toString(),
        now: Instant = Instant.now(),
    ): AgentDelegation {
        val delegation = agentDelegationRepository.save(
            AgentDelegation.create(userId, workspaceId, name, now, AgentCredentialKind.OAUTH),
        )
        agentCredentialRepository.save(
            AgentCredential.oauth(requireNotNull(delegation.id), registeredClientId, authorizationId),
        )
        return delegation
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

/** [Fixtures.diarizedNote] 의 화자 구간 간격과 길이입니다. 길이가 간격보다 짧아 구간끼리 겹치지 않습니다. */
private const val TURN_SPACING_MS = 5_000L
private const val TURN_LENGTH_MS = 4_000L
