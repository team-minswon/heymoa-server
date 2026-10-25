package com.heymoa.auth.application

import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/** 탈퇴 개인 데이터 정리(USER_DELETED)와 남기는 기록·보관 기간(PRO-69, APP-1382). */
class PurgeDeletedUserIT(
    private val withdraw: WithdrawAccountService,
    private val purge: PurgeDeletedUserHandler,
    private val sessions: IssueSessionHandler,
    private val retention: PurgeExpiredRecordsService,
    private val watch: WatchUserDeletionsService,
    private val fixtures: Fixtures,
    private val outbox: OutboxEventStore,
    private val drain: OutboxDrain,
    private val jdbc: JdbcTemplate,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!

    private fun tsid() = TSID.Factory.getTsid().toString()

    private fun userDeletedRows(userId: String) =
        count("SELECT count(*) FROM outbox_events WHERE event_type = 'USER_DELETED' AND aggregate_id = ?", userId)

    private fun purged(userId: String) =
        count("SELECT count(*) FROM users WHERE id = ? AND data_purged_at IS NOT NULL", userId) == 1

    private fun withdraw(user: User) = withdraw(
        WithdrawAccountService.Command(
            user.id!!,
            "회원 탈퇴",
            emptyMap(),
            null,
            null,
        ),
    )

    private fun personalRows(userId: String) = listOf(
        "sessions" to "user_id",
        "desktop_auth_flows" to "user_id",
        "accounts" to "user_id",
        "notifications" to "user_id",
        "notification_settings" to "user_id",
        "marketing_consents" to "user_id",
        "agent_chats" to "user_id",
    ).associate { (table, column) -> table to count("SELECT count(*) FROM $table WHERE $column = ?", userId) }

    @Test
    fun `탈퇴 뒤 개인 행은 0 이고 동의·문의·로그인 기록과 팀 기록 속 이름은 남는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.MEMBER)
        val teammate = fixtures.addMember(f.workspace, role = WorkspaceMemberRole.ADMIN)
        val userId = f.userId
        sessions.issue(userId, "203.0.113.1", "브라우저")
        val chat = fixtures.agentChat(userId, f.workspaceId)
        fixtures.invitationNotification(userId)
        jdbc.update(
            "INSERT INTO notification_settings (user_id) VALUES (?)",
            userId,
        )
        jdbc.update(
            "INSERT INTO marketing_consents (user_id, agreed, agreed_at, updated_at) VALUES (?, true, now(), now())",
            userId,
        )
        jdbc.update(
            "INSERT INTO user_consents (id, user_id, document_type, document_version, agreed_at) VALUES (?, ?, 'PRIVACY', 'v1', now())",
            tsid(),
            userId,
        )
        jdbc.update(
            "INSERT INTO feedbacks (id, user_id, kind, message, created_at, updated_at) VALUES (?, ?, 'QUESTION', '문의', now(), now())",
            tsid(),
            userId,
        )
        jdbc.update(
            "INSERT INTO note_participants (id, note_id, user_id, created_at, updated_at) VALUES (?, ?, ?, now(), now())",
            tsid(),
            f.noteId,
            userId,
        )

        withdraw(f.user)
        drain()

        assertThat(personalRows(userId)).allSatisfy { _, n -> assertThat(n).isZero() }
        assertThat(
            outbox.findAll().filter {
                it.eventType == AiDeletionOutboxEvent.CHAT_DELETED.name
            }.map { it.aggregateId },
        )
            .containsExactly(chat.id)
        assertThat(count("SELECT count(*) FROM users WHERE id = ? AND data_purged_at IS NOT NULL", userId)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM user_consents WHERE user_id = ?", userId)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM feedbacks WHERE user_id = ?", userId)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM login_records WHERE user_id = ?", userId)).isEqualTo(1)
        // 팀 기록: 참석자 행이 남고 이름은 users.name 으로 보인다
        assertThat(
            jdbc.queryForObject(
                "SELECT u.name FROM note_participants p JOIN users u ON u.id = p.user_id WHERE p.note_id = ?",
                String::class.java,
                f.noteId,
            ),
        ).isEqualTo(f.user.name)
        assertThat(count("SELECT count(*) FROM workspace_members WHERE user_id = ?", teammate.id!!)).isEqualTo(1)

        // 다시 받아도 아무것도 안 한다
        TransactionTemplate(transactionManager).executeWithoutResult { purge.purge(userId) }
        assertThat(outbox.findAll().count { it.eventType == AiDeletionOutboxEvent.CHAT_DELETED.name }).isEqualTo(1)
    }

    @Test
    fun `정리는 발행 트랜잭션과 따로 커밋되어 바깥이 롤백돼도 남는다`() {
        val user = fixtures.user()
        withdraw(user)

        // 발행 트랜잭션이 실패 표시를 커밋하려면 정리가 그 트랜잭션을 롤백 전용으로 만들지 않아야 한다(APP-1420)
        TransactionTemplate(transactionManager).executeWithoutResult { status ->
            purge.purge(user.id!!)
            status.setRollbackOnly()
        }

        assertThat(count("SELECT count(*) FROM users WHERE id = ? AND data_purged_at IS NOT NULL", user.id!!))
            .isEqualTo(1)
    }

    @Test
    fun `로그인 한 번이 한 줄로 남고 보관 기간이 지난 기록만 지워진다`() {
        val active = fixtures.user()
        val oldDeleted = fixtures.user()
        val recentDeleted = fixtures.user()
        sessions.issue(active.id!!, null, null)
        jdbc.update(
            "INSERT INTO login_records (user_id, logged_in_at) VALUES (?, now() - interval '4 months')",
            active.id!!,
        )
        listOf(oldDeleted to "400 days", recentDeleted to "300 days").forEach { (user, ago) ->
            jdbc.update("UPDATE users SET deleted_at = now() - interval '$ago' WHERE id = ?", user.id!!)
            jdbc.update(
                "INSERT INTO user_consents (id, user_id, document_type, document_version, agreed_at) VALUES (?, ?, 'TERMS', 'v1', now())",
                tsid(),
                user.id!!,
            )
            jdbc.update(
                "INSERT INTO feedbacks (id, user_id, kind, message, created_at, updated_at) VALUES (?, ?, 'OTHER', '문의', now(), now())",
                tsid(),
                user.id!!,
            )
        }

        listOf("400 days" to "오래된 자유 입력", "300 days" to "최근 자유 입력").forEach { (ago, detail) ->
            jdbc.update(
                "INSERT INTO account_deletion_reasons (reason_code, detail, deleted_on, days_since_signup) " +
                    "VALUES ('OTHER', ?, current_date - interval '$ago', 0)",
                detail,
            )
        }

        retention()

        assertThat(count("SELECT count(*) FROM login_records WHERE user_id = ?", active.id!!)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM user_consents WHERE user_id = ?", oldDeleted.id!!)).isZero()
        assertThat(count("SELECT count(*) FROM feedbacks WHERE user_id = ?", oldDeleted.id!!)).isZero()
        assertThat(count("SELECT count(*) FROM user_consents WHERE user_id = ?", recentDeleted.id!!)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM feedbacks WHERE user_id = ?", recentDeleted.id!!)).isEqualTo(1)
        // 탈퇴 사유는 통계로 남고 1년 지난 자유 입력만 비워진다(APP-1420)
        assertThat(count("SELECT count(*) FROM account_deletion_reasons WHERE detail = '오래된 자유 입력'")).isZero()
        assertThat(count("SELECT count(*) FROM account_deletion_reasons WHERE detail = '최근 자유 입력'")).isEqualTo(1)
    }

    /** 개인정보 삭제의 마지막 안전망. 재시도를 다 써 격리된 정리만 다시 걸고, 진행 중이거나 끝난 것은 건드리지 않는다. */
    @Test
    fun `재시도를 다 쓴 탈퇴 정리만 다시 걸고 드레인하면 개인 행이 0 이 된다`() {
        val stalled = fixtures.user()
        val pending = fixtures.user()
        val done = fixtures.user()
        listOf(stalled, pending, done).forEach { withdraw(it) }
        jdbc.update("INSERT INTO notification_settings (user_id) VALUES (?)", stalled.id!!)
        val userDeleted = "event_type = 'USER_DELETED' AND aggregate_id = ?"
        jdbc.update("UPDATE outbox_events SET status = 'FAILED' WHERE $userDeleted", stalled.id!!)
        jdbc.update("UPDATE outbox_events SET status = 'PUBLISHED', published_at = now() WHERE $userDeleted", done.id!!)
        jdbc.update("UPDATE users SET data_purged_at = now() WHERE id = ?", done.id!!)

        watch(java.time.Duration.ZERO)

        assertThat(userDeletedRows(stalled.id!!)).isEqualTo(2)
        assertThat(userDeletedRows(pending.id!!)).isEqualTo(1)
        assertThat(userDeletedRows(done.id!!)).isEqualTo(1)

        drain()

        assertThat(personalRows(stalled.id!!)).allSatisfy { _, n -> assertThat(n).isZero() }
        assertThat(purged(stalled.id!!)).isTrue()
    }

    /** 정리가 실제로 터져도 그 행은 실패로 표시되어 뒤로 밀리고, 뒤의 행은 막히지 않는다(APP-1420). */
    @Test
    fun `정리가 실패하면 그 행만 재시도로 미뤄지고 다음 사용자의 정리는 끝난다`() {
        val failing = fixtures.user()
        val next = fixtures.user()
        withdraw(failing)
        withdraw(next)
        jdbc.execute(
            """
            CREATE FUNCTION fail_user_purge() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
            BEGIN RAISE EXCEPTION 'purge blocked'; END ${'$'}${'$'}
            """.trimIndent(),
        )
        jdbc.execute(
            "CREATE TRIGGER fail_user_purge BEFORE UPDATE OF data_purged_at ON users FOR EACH ROW " +
                "WHEN (NEW.id = '${failing.id}' AND NEW.data_purged_at IS NOT NULL) EXECUTE FUNCTION fail_user_purge()",
        )
        try {
            drain()
        } finally {
            jdbc.execute("DROP TRIGGER fail_user_purge ON users")
            jdbc.execute("DROP FUNCTION fail_user_purge()")
        }

        val failed = jdbc.queryForMap(
            "SELECT status, retry_count, next_attempt_at > created_at AS deferred FROM outbox_events " +
                "WHERE event_type = 'USER_DELETED' AND aggregate_id = ?",
            failing.id!!,
        )
        assertThat(failed["status"]).isEqualTo("PENDING")
        assertThat(failed["retry_count"]).isEqualTo(1)
        assertThat(failed["deferred"]).isEqualTo(true)
        assertThat(purged(failing.id!!)).isFalse()
        assertThat(purged(next.id!!)).isTrue()
    }
}
