package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.BillingOperatorActionRepository
import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import io.hypersistence.tsid.TSID
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Clock

/** 운영 명령 감사 기록(APP-1576). 추가 전용이라 엔티티 없이 JDBC 로 넣고 읽는다 — 명령 TX(JPA)에 같이 참여한다. */
@Repository
class BillingOperatorActionRepositoryImpl(private val jdbc: NamedParameterJdbcTemplate, private val clock: Clock) :
    BillingOperatorActionRepository {
    override fun findByRequestKey(operatorUserId: String, requestKey: String): BillingOperatorAction? = jdbc.query(
        "SELECT * FROM billing_operator_actions WHERE operator_user_id = :operator AND request_key = :key",
        mapOf("operator" to operatorUserId, "key" to requestKey),
    ) { rs, _ ->
        BillingOperatorAction(
            operatorUserId = rs.getString("operator_user_id"),
            action = BillingOperatorActionKind.valueOf(rs.getString("action")),
            targetKind = BillingReviewKind.valueOf(rs.getString("target_kind")),
            targetId = rs.getString("target_id"),
            workspaceId = rs.getString("workspace_id"),
            subscriptionId = rs.getString("subscription_id"),
            reason = rs.getString("reason"),
            pgTransactionKey = rs.getString("pg_transaction_key"),
            requestKey = rs.getString("request_key"),
            id = rs.getString("id"),
            createdAt = rs.getTimestamp("created_at").toInstant(),
        )
    }.singleOrNull()

    override fun save(action: BillingOperatorAction): BillingOperatorAction {
        val saved = action.copy(id = TSID.Factory.getTsid().toString(), createdAt = clock.instant())
        jdbc.update(
            """
            INSERT INTO billing_operator_actions (id, operator_user_id, action, target_kind, target_id, workspace_id,
              subscription_id, reason, pg_transaction_key, request_key, created_at)
            VALUES (:id, :operator, :action, :targetKind, :targetId, :workspaceId, :subscriptionId, :reason, :pgKey, :key, :createdAt)
            """.trimIndent(),
            mapOf(
                "id" to saved.id,
                "operator" to saved.operatorUserId,
                "action" to saved.action.name,
                "targetKind" to saved.targetKind.name,
                "targetId" to saved.targetId,
                "workspaceId" to saved.workspaceId,
                "subscriptionId" to saved.subscriptionId,
                "reason" to saved.reason,
                "pgKey" to saved.pgTransactionKey,
                "key" to saved.requestKey,
                "createdAt" to Timestamp.from(saved.createdAt),
            ),
        )
        return saved
    }
}
