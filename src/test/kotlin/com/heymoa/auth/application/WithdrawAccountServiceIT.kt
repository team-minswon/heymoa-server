package com.heymoa.auth.application

import com.heymoa.auth.application.exception.WithdrawalConfirmationMismatchException
import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.shared.application.exception.RecordingInProgressException
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.AccountDeletionReasonCode
import com.heymoa.user.domain.User
import com.heymoa.user.domain.UserOutboxEvent
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.application.dto.WorkspaceWithdrawalDecision
import com.heymoa.workspace.application.exception.DeletionPlanChangedException
import com.heymoa.workspace.application.exception.WorkspaceNameMismatchException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class WithdrawAccountServiceIT(
    private val withdraw: WithdrawAccountService,
    private val leave: LeaveWorkspaceService,
    private val accounts: AccountRepository,
    private val users: UserRepository,
    private val startSession: StartTranscriptionSessionService,
    private val fixtures: Fixtures,
    private val outbox: OutboxEventStore,
    private val jdbc: JdbcTemplate,
) : AbstractApiTest() {
    private fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!

    private fun command(
        user: User,
        decisions: Map<String, WithdrawAccountService.Decision> = emptyMap(),
        confirmation: String = "회원 탈퇴",
        detail: String? = null,
    ) = WithdrawAccountService.Command(
        user.id!!,
        confirmation,
        decisions,
        AccountDeletionReasonCode.OTHER,
        detail,
    )

    private fun member(workspace: Workspace, role: WorkspaceMemberRole) = fixtures.addMember(workspace, role = role)

    private fun unchanged(user: User, vararg workspaces: Workspace) {
        assertThat(count("SELECT count(*) FROM users WHERE id = ? AND deleted_at IS NULL", user.id!!)).isEqualTo(1)
        workspaces.forEach {
            assertThat(
                count(
                    "SELECT count(*) FROM workspace_members WHERE workspace_id = ? AND user_id = ?",
                    it.id!!,
                    user.id!!,
                ),
            )
                .isEqualTo(1)
            assertThat(
                count("SELECT count(*) FROM workspaces WHERE id = ? AND status = 'ACTIVE'", it.id!!),
            ).isEqualTo(1)
        }
    }

    @Test
    fun `네 가지 처리를 섞은 계정이 한 번에 탈퇴되고 결과가 규칙과 같다`() {
        val user = fixtures.user("탈퇴자")
        val alone = fixtures.workspace("혼자").also { fixtures.member(it, user, WorkspaceMemberRole.ADMIN) }
        val asMember = fixtures.workspace("멤버로").also {
            member(it, WorkspaceMemberRole.ADMIN)
            fixtures.member(it, user, WorkspaceMemberRole.MEMBER)
        }
        val coAdmin = fixtures.workspace("공동 관리").also {
            member(it, WorkspaceMemberRole.ADMIN)
            fixtures.member(it, user, WorkspaceMemberRole.ADMIN)
        }
        val transfer = fixtures.workspace("넘기기").also { fixtures.member(it, user, WorkspaceMemberRole.ADMIN) }
        val successor = member(transfer, WorkspaceMemberRole.MEMBER)
        val remove = fixtures.workspace("지우기").also { fixtures.member(it, user, WorkspaceMemberRole.ADMIN) }
        member(remove, WorkspaceMemberRole.MEMBER)
        accounts.save(Account.create(user.id!!, AccountProvider.GOOGLE, "google-${user.id}"))
        val token = accessToken(user)
        val detail = "개인정보가 섞인 자유 입력 0101234"

        LogCapture(WithdrawAccountService::class).use { log ->
            withdraw(
                command(
                    user,
                    mapOf(
                        transfer.id!! to
                            WithdrawAccountService.Decision(WorkspaceWithdrawalDecision.TRANSFER, successor.id),
                        remove.id!! to WithdrawAccountService.Decision(WorkspaceWithdrawalDecision.DELETE, null),
                    ),
                    detail = detail,
                ),
            )
            assertThat(log.lines("회원 탈퇴 완료")).singleElement().satisfies({
                assertThat(it).startsWith("회원 탈퇴 완료: userId=${user.id}, reasonCode=")
                assertThat(it).contains("accountAgeDays=", "deletedWorkspaces=", "leftWorkspaces=", "hasDetail=true")
                assertThat(it).doesNotContain(detail, user.email)
            })
        }

        assertThat(count("SELECT count(*) FROM workspace_members WHERE user_id = ?", user.id!!)).isZero()
        listOf(alone, remove).forEach {
            assertThat(
                count("SELECT count(*) FROM workspaces WHERE id = ? AND status = 'DELETING'", it.id!!),
            ).isEqualTo(1)
        }
        listOf(asMember, coAdmin, transfer).forEach {
            assertThat(
                count("SELECT count(*) FROM workspaces WHERE id = ? AND status = 'ACTIVE'", it.id!!),
            ).isEqualTo(1)
        }
        assertThat(
            count(
                "SELECT count(*) FROM workspace_members WHERE workspace_id = ? AND user_id = ? AND role = 'ADMIN'",
                transfer.id!!,
                successor.id!!,
            ),
        ).isEqualTo(1)
        val row = jdbc.queryForMap("SELECT name, email, image, deleted_at FROM users WHERE id = ?", user.id!!)
        assertThat(row["name"]).isEqualTo("탈퇴자")
        assertThat(row["email"] as String).endsWith("@deleted.heymoa.invalid").doesNotContain(user.email)
        assertThat(row["image"]).isNull()
        assertThat(row["deleted_at"]).isNotNull()
        assertThat(count("SELECT count(*) FROM accounts WHERE user_id = ?", user.id!!)).isZero()
        assertThat(jdbc.queryForList("SELECT * FROM account_deletion_reasons WHERE detail = ?", detail).single().keys)
            .containsExactlyInAnyOrder("id", "reason_code", "detail", "deleted_on", "days_since_signup")
        val events = outbox.findAll()
        assertThat(events.filter { it.eventType == UserOutboxEvent.USER_DELETED.name }.map { it.aggregateId })
            .containsExactly(user.id)
        assertThat(
            events.filter {
                it.eventType == WorkspaceOutboxEvent.WORKSPACE_ADMIN_TRANSFERRED_MAIL_REQUESTED.name
            },
        )
            .extracting<Any?> { it.payload["recipientUserId"] }.containsExactly(successor.id)
        given().cookie(cookieName(), token).get("/v1/users/me").then().statusCode(401)
        assertThat(fixtures.user(email = user.email).id).isNotEqualTo(user.id)
    }

    @Test
    fun `공동 관리자 둘이 동시에 탈퇴하면 한 사람만 나가고 늦은 사람은 처리 목록이 바뀌었다고 거절된다`() {
        repeat(ROUNDS) {
            val workspace = fixtures.workspace()
            val a = member(workspace, WorkspaceMemberRole.ADMIN)
            val b = member(workspace, WorkspaceMemberRole.ADMIN)
            member(workspace, WorkspaceMemberRole.MEMBER)
            val (first, second) = Pair(command(a), command(b))

            val results = runConcurrently({ withdraw(first) }, { withdraw(second) })

            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.mapNotNull { it.exceptionOrNull() }).allMatch { it is DeletionPlanChangedException }
            assertThat(
                count(
                    "SELECT count(*) FROM workspace_members WHERE workspace_id = ? AND role = 'ADMIN'",
                    workspace.id!!,
                ),
            )
                .isEqualTo(1)
        }
    }

    @Test
    fun `승계 대상이 그사이 나갔거나 화면 선택이 지금 상태와 다르면 거절되고 아무것도 바뀌지 않는다`() {
        val user = fixtures.user()
        val workspace = fixtures.workspace().also { fixtures.member(it, user, WorkspaceMemberRole.ADMIN) }
        val successor = member(workspace, WorkspaceMemberRole.MEMBER)
        val stay = member(workspace, WorkspaceMemberRole.MEMBER)
        leave(workspace.id!!, successor.id!!, workspace.name)

        assertThatThrownBy {
            withdraw(
                command(
                    user,
                    mapOf(
                        workspace.id!! to WithdrawAccountService.Decision(
                            WorkspaceWithdrawalDecision.TRANSFER,
                            successor.id,
                        ),
                    ),
                ),
            )
        }.isInstanceOf(DeletionPlanChangedException::class.java)
        assertThatThrownBy { withdraw(command(user)) }.isInstanceOf(DeletionPlanChangedException::class.java)
        assertThatThrownBy {
            withdraw(
                command(
                    user,
                    mapOf("0NOTMYWORKSPC" to WithdrawAccountService.Decision(WorkspaceWithdrawalDecision.DELETE, null)),
                ),
            )
        }.isInstanceOf(DeletionPlanChangedException::class.java)

        unchanged(user, workspace)
        assertThat(stay.id).isNotNull()
    }

    @Test
    fun `언어와 무관한 확인 값과 이전 한국어 문구로 모두 탈퇴한다`() {
        listOf("DELETE_ACCOUNT", "회원 탈퇴").forEach { confirmation ->
            val user = fixtures.user()

            withdraw(command(user, confirmation = confirmation))

            assertThat(users.findById(user.id!!)!!.isDeleted).isTrue()
        }
    }

    @Test
    fun `녹음 중이거나 문구가 틀리면 거절되고 아무것도 바뀌지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        startSession(StartTranscriptionSessionCommand(f.userId, f.noteId, "client"))

        assertThatThrownBy { withdraw(command(f.user)) }.isInstanceOf(RecordingInProgressException::class.java)
        assertThatThrownBy { withdraw(command(f.user, confirmation = "회원탈퇴")) }
            .isInstanceOf(WithdrawalConfirmationMismatchException::class.java)

        unchanged(f.user, f.workspace)
        assertThat(outbox.findAll().filter { it.eventType == UserOutboxEvent.USER_DELETED.name }).isEmpty()
    }

    @Test
    fun `나가기는 확인 이름이 틀리면 거절되고 공백만 다르면 나간다`() {
        val workspace = fixtures.workspace("디자인 팀")
        val user = member(workspace, WorkspaceMemberRole.MEMBER)
        member(workspace, WorkspaceMemberRole.ADMIN)

        assertThatThrownBy {
            leave(workspace.id!!, user.id!!, "디자인팀")
        }.isInstanceOf(WorkspaceNameMismatchException::class.java)
        assertThat(count("SELECT count(*) FROM workspace_members WHERE user_id = ?", user.id!!)).isEqualTo(1)

        leave(workspace.id!!, user.id!!, "  디자인 팀 ")

        assertThat(count("SELECT count(*) FROM workspace_members WHERE user_id = ?", user.id!!)).isZero()
    }

    @Test
    fun `이 워크스페이스에서 녹음 중이면 나가기가 탈퇴와 같은 오류로 거절된다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.MEMBER)
        fixtures.addMember(f.workspace, role = WorkspaceMemberRole.ADMIN)
        startSession(StartTranscriptionSessionCommand(f.userId, f.noteId, "client"))

        assertThatThrownBy { leave(f.workspaceId, f.userId, f.workspace.name) }
            .isInstanceOf(RecordingInProgressException::class.java)

        unchanged(f.user, f.workspace)
    }

    @Test
    fun `탈퇴와 관리자의 워크스페이스 삭제가 겹쳐도 둘 다 성공하고 한 번만 지운다`() {
        repeat(ROUNDS) {
            val workspace = fixtures.workspace()
            val admin = member(workspace, WorkspaceMemberRole.ADMIN)
            val leaver = member(workspace, WorkspaceMemberRole.MEMBER)
            val withdrawal = command(leaver)

            val results = runConcurrently(
                { withdraw(withdrawal) },
                { deleteWorkspace(admin.id!!, workspace.id!!, workspace.name) },
            )

            assertThat(results).allMatch { it.isSuccess }
            assertThat(
                count("SELECT count(*) FROM users WHERE id = ? AND deleted_at IS NOT NULL", leaver.id!!),
            ).isEqualTo(1)
            assertThat(count("SELECT count(*) FROM workspaces WHERE id = ? AND status = 'DELETING'", workspace.id!!))
                .isEqualTo(1)
            assertThat(
                outbox.findAll().filter {
                    it.eventType == WorkspaceOutboxEvent.WORKSPACE_DELETED.name && it.aggregateId == workspace.id
                },
            ).hasSize(1)
        }
    }

    @Test
    fun `유일한 관리자의 탈퇴 삭제 선택과 같은 사람의 워크스페이스 삭제가 겹쳐도 한 번만 지운다`() {
        repeat(ROUNDS) {
            val workspace = fixtures.workspace()
            val admin = member(workspace, WorkspaceMemberRole.ADMIN)
            member(workspace, WorkspaceMemberRole.MEMBER)
            val withdrawal = command(
                admin,
                mapOf(workspace.id!! to WithdrawAccountService.Decision(WorkspaceWithdrawalDecision.DELETE, null)),
            )

            val (withdrew, deleted) = runConcurrently(
                { withdraw(withdrawal) },
                { deleteWorkspace(admin.id!!, workspace.id!!, workspace.name) },
            )

            assertThat(withdrew.isSuccess).isTrue()
            if (deleted.isFailure) {
                assertThat(deleted.exceptionOrNull()).isInstanceOf(WorkspaceNotFoundException::class.java)
            }
            assertThat(
                outbox.findAll().filter {
                    it.eventType == WorkspaceOutboxEvent.WORKSPACE_DELETED.name && it.aggregateId == workspace.id
                },
            ).hasSize(1)
        }
    }

    @Test
    fun `녹음 시작과 탈퇴가 겹치면 둘 중 하나만 이기고 탈퇴자에게 열린 세션이 남지 않는다`() {
        repeat(ROUNDS) {
            val f = fixtures.memberWithNote(WorkspaceMemberRole.MEMBER)
            fixtures.addMember(f.workspace, role = WorkspaceMemberRole.ADMIN)
            val withdrawal = command(f.user)

            val (started, withdrew) = runConcurrently(
                {
                    startSession(StartTranscriptionSessionCommand(f.userId, f.noteId, "client"))
                    Unit
                },
                { withdraw(withdrawal) },
            )

            if (withdrew.isSuccess) {
                assertThat(started.isFailure).isTrue()
                assertThat(
                    count(
                        "SELECT count(*) FROM transcription_sessions WHERE started_by_user_id = ? AND status IN ('READY','ACTIVE')",
                        f.userId,
                    ),
                ).isZero()
            } else {
                assertThat(withdrew.exceptionOrNull()).isInstanceOf(RecordingInProgressException::class.java)
                unchanged(f.user, f.workspace)
            }
        }
    }

    @Test
    fun `같은 탈퇴가 동시에 두 번 와도 둘 다 성공하고 한 번만 처리된다`() {
        repeat(ROUNDS) {
            val workspace = fixtures.workspace()
            member(workspace, WorkspaceMemberRole.ADMIN)
            val user = member(workspace, WorkspaceMemberRole.MEMBER)
            val alone = fixtures.user()
            listOf(command(user), command(alone)).forEach { withdrawal ->
                val results = runConcurrently({ withdraw(withdrawal) }, { withdraw(withdrawal) })

                assertThat(results).allMatch { it.isSuccess }
                assertThat(
                    outbox.findAll().filter {
                        it.eventType == UserOutboxEvent.USER_DELETED.name && it.aggregateId == withdrawal.userId
                    },
                ).hasSize(1)
            }
        }
        val user = fixtures.user()
        withdraw(command(user))
        withdraw(command(user))
    }

    @Test
    fun `탈퇴하면 그 사람에게 온 초대의 받는 주소가 자리표시로 바뀐다`() {
        val user = fixtures.user()
        val workspace = fixtures.workspace()
        val inviter = member(workspace, WorkspaceMemberRole.ADMIN)
        val other = fixtures.workspace()
        fixtures.invitation(workspace, inviter.id!!, inviteeId = user.id, inviteeEmail = user.email.lowercase())
        fixtures.invitation(other, inviter.id!!, inviteeEmail = user.email.lowercase())

        withdraw(command(user))

        assertThat(count("SELECT count(*) FROM workspace_invitations WHERE invitee_email = ?", user.email.lowercase()))
            .isZero()
        assertThat(
            count(
                "SELECT count(*) FROM workspace_invitations WHERE invitee_email = ? AND status = 'EXPIRED'",
                "deleted+${user.id}@deleted.heymoa.invalid",
            ),
        ).isEqualTo(2)
    }

    @org.springframework.beans.factory.annotation.Autowired
    private lateinit var deleteWorkspace: com.heymoa.workspace.application.DeleteWorkspaceService

    private companion object {
        const val ROUNDS = 4
    }
}
