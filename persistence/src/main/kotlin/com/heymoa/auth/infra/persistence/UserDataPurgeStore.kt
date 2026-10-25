package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.UserDataPurgePort
import com.heymoa.auth.application.UserDataPurgePort.RetentionResult
import com.heymoa.shared.domain.SERVICE_ZONE
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

/**
 * 탈퇴한 사용자의 개인 데이터 정리와 보관 기간(PRO-69, APP-1382).
 *
 * 지우는 것: 세션(로그인 기기·IP·브라우저), 데스크톱 인증 흐름, 로그인 수단, 그 사람의 알림·알림 설정·알림 선호·광고성 정보 수신 동의·메일 하루 상한 카운터,
 * 그 사람이 연결해 둔 도구 연동. 개인 채팅은 여기서 지우지 않는다 — 부르는 쪽이 대화를 지우는 하나의 길(`AgentChatPurgePort`)로
 * 먼저 지운다(APP-1415).
 *
 * 남기는 것과 이유:
 * - 사용자 행(이름만, 이메일은 자리표시) — 팀 기록(참석·승인·화자·할 일 담당·검토 작성)이 가리킨다
 * - 동의 기록(문서 종류·버전·일시만 있다), 문의 기록 — 탈퇴 뒤 1년([deleteExpiredRecords])
 * - 탈퇴 사유 통계 — 사용자와 떼어 남기고 자유 입력만 1년 뒤 비운다([deleteExpiredRecords])
 * - 로그인 기록(사용자 id·시각) — 3개월([deleteExpiredRecords])
 * - 회수된 외부 에이전트 위임 — 사용 내역은 그 워크스페이스의 기록이다. 자격과 인가 기록(토큰)은 회수가 지웠다(APP-1420)
 * - FK 없이 사용자 id 를 든 팀 기록 열(분석 요청·회의 결과 메일 요청자·수신자, 공유 메일 요청자, 검토 항목 작성자, 안건 작성자,
 *   할 일 담당, 중지 회의 후속 수신자) — id 만 있고 개인정보가 아니다. 후속 수신자는 멤버 행이 없어 메일이 안 나간다
 */
@Repository
class UserDataPurgeStore(private val entityManager: EntityManager) : UserDataPurgePort {
    override fun lockUnpurged(userId: String): Boolean = entityManager.createNativeQuery(
        "SELECT id FROM users WHERE id = :id AND deleted_at IS NOT NULL AND data_purged_at IS NULL FOR UPDATE",
        String::class.java,
    ).setParameter("id", userId).resultList.isNotEmpty()

    override fun purge(userId: String, now: Instant) {
        listOf(
            "DELETE FROM sessions WHERE user_id = :id",
            "DELETE FROM desktop_auth_flows WHERE user_id = :id",
            "DELETE FROM accounts WHERE user_id = :id",
            "DELETE FROM notifications WHERE user_id = :id",
            "DELETE FROM notification_preferences WHERE user_id = :id",
            "DELETE FROM notification_settings WHERE user_id = :id",
            "DELETE FROM marketing_consents WHERE user_id = :id",
            "DELETE FROM user_mail_daily_counters WHERE user_id = :id",
            "DELETE FROM tool_connections WHERE connected_by_user_id = :id",
        ).forEach { entityManager.createNativeQuery(it).setParameter("id", userId).executeUpdate() }
        entityManager.createNativeQuery("UPDATE users SET data_purged_at = :now WHERE id = :id")
            .setParameter("now", Timestamp.from(now)).setParameter("id", userId).executeUpdate()
    }

    override fun stalled(since: Instant): List<String> = entityManager.createNativeQuery(
        """
        SELECT u.id FROM users u
        WHERE u.deleted_at IS NOT NULL AND u.data_purged_at IS NULL AND u.deleted_at < :since
            AND NOT EXISTS (SELECT 1 FROM outbox_events o
                WHERE o.event_type = 'USER_DELETED' AND o.aggregate_id = u.id AND o.status = 'PENDING')
        ORDER BY u.deleted_at
        """.trimIndent(),
        String::class.java,
    ).setParameter("since", Timestamp.from(since)).resultList.map { it as String }

    override fun unpurgedCount(): Long = (
        entityManager.createNativeQuery(
            "SELECT count(*) FROM users WHERE deleted_at IS NOT NULL AND data_purged_at IS NULL",
        ).singleResult as Number
        ).toLong()

    override fun deleteExpiredRecords(loginBefore: Instant, deletedBefore: Instant): RetentionResult {
        fun delete(sql: String, at: Instant) =
            entityManager.createNativeQuery(sql).setParameter("at", Timestamp.from(at)).executeUpdate()
        return RetentionResult(
            loginRecords = delete("DELETE FROM login_records WHERE logged_in_at < :at", loginBefore),
            consents = delete(
                "DELETE FROM user_consents c USING users u WHERE c.user_id = u.id AND u.deleted_at < :at",
                deletedBefore,
            ),
            feedbacks = delete(
                "DELETE FROM feedbacks f USING users u WHERE f.user_id = u.id AND u.deleted_at < :at",
                deletedBefore,
            ),
            reasonDetails = entityManager.createNativeQuery(
                "UPDATE account_deletion_reasons SET detail = NULL WHERE detail IS NOT NULL AND deleted_on < :on",
            ).setParameter("on", deletedBefore.atZone(SERVICE_ZONE).toLocalDate()).executeUpdate(),
        )
    }
}
