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

    fun description(projectId: String, description: String = "저장한 설명"): Project = projectStore.saveAndFlush(
        requireNotNull(projectStore.findById(projectId)).apply { update(name, description) },
    )

    fun advanceApproval(projectId: String, workspaceId: String): Project =
        projectStore.advanceApproval(projectId, workspaceId)

    fun note(project: Project, title: String = "회의"): Note =
        noteStore.saveAndFlush(Note.create(requireNotNull(project.id), title))

    fun endedNote(project: Project, userId: String, title: String = "회의"): Note = noteStore.saveAndFlush(
        note(project, title).apply {
            startMeetingBy(userId)
            endMeeting(Instant.now())
        },
    )

    fun agentChat(userId: String, workspaceId: String, title: String? = null): AgentChat =
        agentChatStore.saveAndFlush(AgentChat.create(userId, workspaceId, title))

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

    fun session(noteId: String): TranscriptionSession = transcriptionSessionJpaRepository.saveAndFlush(
        TranscriptionSession.create(noteId, null, Instant.now().plusSeconds(600)),
    )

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

    fun meetingReview(noteId: String): MeetingReviewSnapshot =
        requireNotNull(TransactionTemplate(transactionManager).execute { createMeetingReview.ensure(noteId) })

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

    fun endNode(projectId: String, itemId: String, at: Instant, approvalId: String) {
        projectKnowledgeRepository.saveNode(
            requireNotNull(projectKnowledgeRepository.findNode(projectId, itemId)).apply { end(at, approvalId) },
        )
    }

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

    fun knowledgeRelation(
        projectId: String,
        approvalId: String,
        source: KnowledgeEndpoint,
        target: KnowledgeEndpoint,
        kind: String = "CAUSES",
    ): KnowledgeRelation = projectKnowledgeRepository.saveRelation(
        KnowledgeRelation.create(projectId, approvalId, source, target, kind, "관계 이름", 1, "관계 이유"),
    )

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

    fun noteOnly(): Note = note(project(workspace()))

    fun foreignTask(content: String = "남의 할 일"): ProjectTask =
        task(requireNotNull(project(workspace("남의 팀")).id), content)

    fun liveTurn(message: String = "질문", scope: List<ScopeRef> = emptyList()): LiveTurn {
        val f = memberWithNote()
        val chatId = requireNotNull(agentChat(f.userId, f.workspaceId).id)
        return LiveTurn(f, chatId, startAgentChatTurn.start(f.userId, chatId, message, scope))
    }

    fun liveTurn(card: ScopeRefKind, message: String = "질문"): LiveTurn {
        val f = memberWithNote()
        val chatId = requireNotNull(agentChat(f.userId, f.workspaceId).id)
        val scope = when (card) {
            ScopeRefKind.NOTE -> listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId))
            ScopeRefKind.PROJECT -> listOf(ScopeRef(ScopeRefKind.PROJECT, f.projectId))
        }
        return LiveTurn(f, chatId, startAgentChatTurn.start(f.userId, chatId, message, scope))
    }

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

    fun speakerLabelResolvedTo(f: MemberWithNote, label: String = "S1"): Assignee {
        val session = requireNotNull(session(f.noteId).id)
        transcriptSegmentRepository.save(
            TranscriptSegment.create(session, f.noteId, 1, "발언", 0, 99).apply { assignSpeaker(label) },
        )
        val participant = noteParticipants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId))).single()
        speakerAssignments.save(SpeakerAssignment.create(f.noteId, label, participant.id, f.userId))
        return Assignee.speaker(f.noteId, label)
    }

    fun diarizedNote(f: MemberWithNote, vararg labels: String): Map<String, String> {
        noteParticipants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId)))
        val job = diarizationJobs.save(
            DiarizationJob.create(f.noteId).apply { conclude(DiarizationOutcome.SUCCEEDED) },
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

    fun changeSources(taskId: String): List<String?> =
        taskRevisions.findAll().filter { it.taskId == taskId }.sortedBy { it.revision }.map { it.changeSource?.name }

    fun revisionDelegations(taskId: String): List<String?> =
        taskRevisions.findAll().filter { it.taskId == taskId }.sortedBy { it.revision }.map { it.delegationId }

    fun invitationNotification(userId: String): Notification {
        val workspace = workspace("초대하는팀")
        val admin = addMember(workspace, "관리자", WorkspaceMemberRole.ADMIN)
        val invitation = invitation(workspace, requireNotNull(admin.id), userId)
        return notifications.save(Notification.workspaceInvitation(userId, requireNotNull(invitation.id)))
    }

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

    fun addMember(
        workspace: Workspace,
        name: String = "테스트2",
        role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER,
    ): User = user(name).also { member(workspace, it, role) }

    private fun uniqueEmail(): String = "${UUID.randomUUID()}@example.com"
}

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

private const val TURN_SPACING_MS = 5_000L
private const val TURN_LENGTH_MS = 4_000L
