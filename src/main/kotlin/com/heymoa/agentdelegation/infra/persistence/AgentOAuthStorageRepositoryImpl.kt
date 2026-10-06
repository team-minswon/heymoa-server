package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentOAuthStorageRepository
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

/**
 * SAS 표는 엔티티가 없어 `JdbcTemplate` 으로 지운다. 교환 안 된 기록은 외래 키 때문에 자격 → 위임 → 인가 기록 순서로
 * 지우고, 부르는 쪽 트랜잭션 하나에서 돈다.
 */
@Repository
class AgentOAuthStorageRepositoryImpl(private val jdbcTemplate: JdbcTemplate) : AgentOAuthStorageRepository {
    override fun deleteUnusedClientsIssuedBefore(issuedBefore: Instant): Int = jdbcTemplate.update(
        """
            delete from oauth2_registered_client c
            where c.client_id_issued_at < ?
              and not exists (select 1 from oauth2_authorization a where a.registered_client_id = c.id)
              and not exists (select 1 from agent_credentials cr where cr.oauth_registered_client_id = c.id)
        """.trimIndent(),
        Timestamp.from(issuedBefore),
    )

    override fun deleteAbandonedAuthorizations(createdBefore: Instant): Int = jdbcTemplate.update(
        """
            delete from oauth2_authorization
            where authorization_code_value is null and access_token_value is null and created_at < ?
        """.trimIndent(),
        Timestamp.from(createdBefore),
    )

    override fun deleteUnexchangedAuthorizations(now: Instant): Int {
        val at = Timestamp.from(now)
        val delegationIds = jdbcTemplate.queryForList(
            """
                delete from agent_credentials cr
                using oauth2_authorization a
                where cr.oauth_authorization_id = a.id
                  and $UNEXCHANGED
                returning cr.delegation_id
            """.trimIndent(),
            String::class.java,
            at,
        )
        if (delegationIds.isNotEmpty()) {
            jdbcTemplate.update(
                "delete from agent_delegations where id in (${delegationIds.joinToString { "?" }})",
                *delegationIds.toTypedArray(),
            )
        }
        return jdbcTemplate.update("delete from oauth2_authorization a where $UNEXCHANGED", at)
    }

    override fun deleteFinishedAuthorizations(expiredBefore: Instant): Int = jdbcTemplate.update(
        """
            delete from oauth2_authorization
            where access_token_value is not null and access_token_expires_at < ? and refresh_token_value is null
        """.trimIndent(),
        Timestamp.from(expiredBefore),
    )

    private companion object {
        /** 코드는 있는데 토큰으로 바뀌지 않았고 코드가 만료됐다. 자리표시자 하나(지금)를 받는다. */
        const val UNEXCHANGED = "a.authorization_code_value is not null and a.access_token_value is null " +
            "and a.authorization_code_expires_at < ?"
    }
}
