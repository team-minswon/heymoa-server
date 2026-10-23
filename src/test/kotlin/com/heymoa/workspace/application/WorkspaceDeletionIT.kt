package com.heymoa.workspace.application

import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.shared.application.ReauthProofPort
import com.heymoa.shared.application.exception.ReauthRequiredException
import com.heymoa.shared.application.exception.RecordingInProgressException
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ReauthPurpose
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNameMismatchException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * 워크스페이스 삭제 상태 기계(PRO-69, APP-1380). 요청 트랜잭션이 접근을 막고, 아웃박스 걸음이 노트를 하나씩 지운 뒤 마지막
 * 트랜잭션이 나머지를 지운다. 경합 검사는 어느 쪽이 이겨도 지켜야 할 최종 행만 본다.
 */
class WorkspaceDeletionIT(
    private val deleteWorkspace: DeleteWorkspaceService,
    private val acceptById: AcceptWorkspaceInvitationService,
    private val acceptByToken: AcceptWorkspaceInvitationByTokenService,
    private val invitationTokens: InvitationTokenCodec,
    private val step: ContinueWorkspaceDeletionHandler,
    private val watch: WatchWorkspaceDeletionsService,
    private val proofs: ReauthProofPort,
    private val fixtures: Fixtures,
    private val outbox: OutboxEventStore,
    private val drain: OutboxDrain,
    private val jdbc: JdbcTemplate,
    private val transactionManager: PlatformTransactionManager,
) : AbstractApiTest() {
    private fun admin(): MemberWithNote = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)

    private fun proof(userId: String) = proofs.issue(userId, ReauthPurpose.WORKSPACE_DELETION)

    private fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!

    private fun events(type: String) = outbox.findAll().filter { it.eventType == type }

    @Test
    fun `노트·프로젝트·채팅·위임·연동·초대가 있는 워크스페이스가 끝까지 지워지고 ai 알림과 멤버 메일이 남는다`() {
        val f = admin()
        val member = fixtures.addMember(f.workspace)
        fixtures.note(f.project, "두 번째 회의")
        fixtures.approvedNodes(f, ProposalKind.DECISION to "남는 결정")
        val chat = fixtures.agentChat(f.userId, f.workspaceId)
        fixtures.oauthDelegation(f.userId, f.workspaceId)
        fixtures.toolConnection(f.workspace, f.user)
        fixtures.invitation(f.workspace, f.userId)
        val token = accessToken(member)

        deleteWorkspace(f.userId, f.workspaceId, "  ${f.workspace.name} ", proof(f.userId))

        // 커밋 직후: 멤버가 없어 다른 멤버의 다음 요청이 404 다
        given().cookie(cookieName(), token).get("/v1/workspaces/${f.workspaceId}").then().statusCode(404)
        assertThat(count("SELECT count(*) FROM workspaces WHERE id = ? AND status = 'DELETING'", f.workspaceId))
            .isEqualTo(1)
        assertThat(
            count(
                "SELECT count(*) FROM workspace_invitations WHERE workspace_id = ? AND status = 'PENDING'",
                f.workspaceId,
            ),
        )
            .isZero()

        drain()

        assertThat(count("SELECT count(*) FROM workspaces WHERE id = ?", f.workspaceId)).isZero()
        assertThat(count("SELECT count(*) FROM projects WHERE workspace_id = ?", f.workspaceId)).isZero()
        assertThat(count("SELECT count(*) FROM notes WHERE project_id = ?", f.projectId)).isZero()
        assertThat(count("SELECT count(*) FROM agent_chats WHERE workspace_id = ?", f.workspaceId)).isZero()
        assertThat(count("SELECT count(*) FROM agent_delegations WHERE workspace_id = ?", f.workspaceId)).isZero()
        assertThat(count("SELECT count(*) FROM tool_connections WHERE workspace_id = ?", f.workspaceId)).isZero()
        assertThat(count("SELECT count(*) FROM meeting_approvals WHERE project_id = ?", f.projectId)).isZero()
        assertThat(events(NoteOutboxEvent.NOTE_DELETED.name)).hasSize(2)
        assertThat(events(AiDeletionOutboxEvent.PROJECT_DELETED.name).map { it.payload["projectId"] })
            .containsExactly(f.projectId)
        assertThat(events(AiDeletionOutboxEvent.CHAT_DELETED.name).map { it.payload["chatId"] })
            .containsExactly(chat.id)
        assertThat(
            events(WorkspaceOutboxEvent.WORKSPACE_DELETED_MAIL_REQUESTED.name).map {
                it.payload["recipientUserId"]
            },
        )
            .containsExactlyInAnyOrder(f.userId, member.id)
        // 사용자 행은 남는다
        assertThat(count("SELECT count(*) FROM users WHERE id IN (?, ?)", f.userId, member.id!!)).isEqualTo(2)
    }

    @Test
    fun `관리자가 아니거나 이름이 틀리거나 증명이 없거나 녹음 중이면 거절하고 아무것도 바뀌지 않는다`() {
        val f = admin()
        val member = fixtures.addMember(f.workspace)
        val memberId = requireNotNull(member.id)

        assertThatThrownBy { deleteWorkspace(memberId, f.workspaceId, f.workspace.name, proof(memberId)) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
        assertThatThrownBy { deleteWorkspace(f.userId, f.workspaceId, "다른 이름", proof(f.userId)) }
            .isInstanceOf(WorkspaceNameMismatchException::class.java)
        assertThatThrownBy { deleteWorkspace(f.userId, f.workspaceId, f.workspace.name, null) }
            .isInstanceOf(ReauthRequiredException::class.java)
        assertThatThrownBy {
            deleteWorkspace(
                f.userId,
                f.workspaceId,
                f.workspace.name,
                proofs.issue(f.userId, ReauthPurpose.ACCOUNT_DELETION),
            )
        }.isInstanceOf(ReauthRequiredException::class.java)
        fixtures.session(f.noteId)
        val recordingProof = proof(f.userId)
        assertThatThrownBy { deleteWorkspace(f.userId, f.workspaceId, f.workspace.name, recordingProof) }
            .isInstanceOf(RecordingInProgressException::class.java)

        assertThat(count("SELECT count(*) FROM workspace_members WHERE workspace_id = ?", f.workspaceId)).isEqualTo(2)
        assertThat(
            count("SELECT count(*) FROM workspaces WHERE id = ? AND status = 'ACTIVE'", f.workspaceId),
        ).isEqualTo(1)
        assertThat(events(WorkspaceOutboxEvent.WORKSPACE_DELETED.name)).isEmpty()
        // 거절된 요청은 증명을 쓰지 않는다 — 녹음을 끝내고 같은 증명으로 다시 한다
        assertThat(proofs.isValid(recordingProof, f.userId, ReauthPurpose.WORKSPACE_DELETION)).isTrue()
    }

    @Test
    fun `성공한 증명은 다시 쓰지 못한다`() {
        val f = admin()
        val proof = proof(f.userId)

        deleteWorkspace(f.userId, f.workspaceId, f.workspace.name, proof)

        assertThat(proofs.isValid(proof, f.userId, ReauthPurpose.WORKSPACE_DELETION)).isFalse()
    }

    @Test
    fun `공동 관리자 둘이 동시에 지워도 삭제는 한 번만 시작된다`() {
        repeat(ROUNDS) {
            val f = admin()
            val other = fixtures.addMember(f.workspace, role = WorkspaceMemberRole.ADMIN)
            val otherId = requireNotNull(other.id)
            val (a, b) = Pair(proof(f.userId), proof(otherId))

            val results = runConcurrently(
                { deleteWorkspace(f.userId, f.workspaceId, f.workspace.name, a) },
                { deleteWorkspace(otherId, f.workspaceId, f.workspace.name, b) },
            )

            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.mapNotNull { it.exceptionOrNull() }).allMatch { it is WorkspaceNotFoundException }
            assertThat(events(WorkspaceOutboxEvent.WORKSPACE_DELETED.name).filter { it.aggregateId == f.workspaceId })
                .hasSize(1)
        }
    }

    @Test
    fun `초대 수락과 삭제가 겹쳐도 삭제 중인 워크스페이스에 멤버가 남지 않는다 - 두 경로`() {
        repeat(ROUNDS) { round ->
            val f = admin()
            val invitee = fixtures.user()
            val inviteeId = requireNotNull(invitee.id)
            val byToken = round % 2 == 1
            val issued = invitationTokens.issue()
            val invitation = fixtures.invitation(f.workspace, f.userId, inviteeId, invitee.email)
            if (byToken) {
                jdbc.update(
                    "UPDATE workspace_invitations SET token_digest = ? WHERE id = ?",
                    issued.digest,
                    invitation.id,
                )
            }
            val proof = proof(f.userId)

            val (accepted, deleted) = runConcurrently(
                {
                    if (byToken) acceptByToken(issued.token, inviteeId) else acceptById(invitation.id!!, inviteeId)
                    Unit
                },
                { deleteWorkspace(f.userId, f.workspaceId, f.workspace.name, proof) },
            )

            assertThat(deleted.isSuccess).isTrue()
            assertThat(count("SELECT count(*) FROM workspace_members WHERE workspace_id = ?", f.workspaceId)).isZero()
            if (accepted.isFailure) {
                assertThat(accepted.exceptionOrNull()).isInstanceOfAny(
                    WorkspaceNotFoundException::class.java,
                    com.heymoa.workspace.application.exception.InvitationNotPendingException::class.java,
                )
            }
        }
    }

    @Test
    fun `걸음이 중간에 끊겨도 다시 돌면 남은 것만 지우고 그사이 생긴 노트도 지운다`() {
        val f = admin()
        fixtures.note(f.project, "둘째")
        deleteWorkspace(f.userId, f.workspaceId, f.workspace.name, proof(f.userId))
        // 걸음 하나를 아웃박스 밖에서 돌리고(노트 하나 삭제) 그 걸음의 다음 행은 버린 것처럼 둔다
        TransactionTemplate(transactionManager).executeWithoutResult { step.step(f.workspaceId, f.userId) }
        assertThat(count("SELECT count(*) FROM notes WHERE project_id = ?", f.projectId)).isEqualTo(1)
        // 삭제 중에 끼어든 노트(이론상 막혀 있지만 마지막 트랜잭션이 다시 확인하는지 본다)
        fixtures.note(f.project, "늦게 생긴 회의")
        jdbc.update("UPDATE outbox_events SET status = 'FAILED' WHERE event_type = 'WORKSPACE_DELETED'")

        watch(java.time.Duration.ZERO)
        drain()

        assertThat(count("SELECT count(*) FROM workspaces WHERE id = ?", f.workspaceId)).isZero()
        assertThat(count("SELECT count(*) FROM notes WHERE project_id = ?", f.projectId)).isZero()
    }

    @Test
    fun `녹음 시작과 삭제가 겹치면 둘 중 하나만 이기고 지운 워크스페이스에 열린 세션이 남지 않는다`() {
        repeat(ROUNDS) {
            val f = admin()
            val proof = proof(f.userId)

            val (started, deleted) = runConcurrently(
                {
                    startSession(f)
                    Unit
                },
                { deleteWorkspace(f.userId, f.workspaceId, f.workspace.name, proof) },
            )

            if (deleted.isSuccess) {
                assertThat(started.isFailure).isTrue()
                assertThat(
                    count(
                        "SELECT count(*) FROM transcription_sessions WHERE note_id = ? AND status IN ('READY','ACTIVE')",
                        f.noteId,
                    ),
                )
                    .isZero()
            } else {
                assertThat(deleted.exceptionOrNull()).isInstanceOf(RecordingInProgressException::class.java)
                assertThat(started.isSuccess).isTrue()
            }
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    private lateinit var startTranscription: com.heymoa.transcription.application.StartTranscriptionSessionService

    private fun startSession(f: MemberWithNote) = startTranscription(
        com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand(f.userId, f.noteId, "client-1"),
    )

    private companion object {
        const val ROUNDS = 4
    }
}
