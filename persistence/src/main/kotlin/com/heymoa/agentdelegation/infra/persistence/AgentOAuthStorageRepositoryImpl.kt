package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentOAuthStorageRepository
import com.heymoa.agentdelegation.application.RetiredRefreshToken
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

@Repository
class AgentOAuthStorageRepositoryImpl(private val jdbcTemplate: JdbcTemplate) : AgentOAuthStorageRepository {
    override fun lockAuthorizationByState(state: String) {
        jdbcTemplate.queryForList(
            "select id from oauth2_authorization where state = ? for update",
            String::class.java,
            state,
        )
    }

    override fun lockAuthorizationByCode(storedCode: String) {
        jdbcTemplate.queryForList(
            "select id from oauth2_authorization where authorization_code_value = ? for update",
            String::class.java,
            storedCode,
        )
    }

    override fun lockAuthorizationByRefreshToken(storedRefreshToken: String): String? = jdbcTemplate.queryForList(
        "select id from oauth2_authorization where refresh_token_value = ? for update",
        String::class.java,
        storedRefreshToken,
    ).firstOrNull()

    override fun retireRefreshToken(retired: RetiredRefreshToken) {
        jdbcTemplate.update(
            """
                insert into agent_oauth_retired_refresh_tokens (token_digest, authorization_id, retired_at, expires_at)
                values (?, ?, ?, ?)
            """.trimIndent(),
            retired.storedValue,
            retired.authorizationId,
            Timestamp.from(retired.retiredAt),
            Timestamp.from(retired.expiresAt),
        )
    }

    override fun findRetiredRefreshToken(storedRefreshToken: String): RetiredRefreshToken? = jdbcTemplate.query(
        """
            select token_digest, authorization_id, retired_at, expires_at
            from agent_oauth_retired_refresh_tokens where token_digest = ?
        """.trimIndent(),
        { rs, _ ->
            RetiredRefreshToken(
                storedValue = rs.getString("token_digest"),
                authorizationId = rs.getString("authorization_id"),
                retiredAt = rs.getTimestamp("retired_at").toInstant(),
                expiresAt = rs.getTimestamp("expires_at").toInstant(),
            )
        },
        storedRefreshToken,
    ).firstOrNull()

    override fun deleteExpiredRetiredRefreshTokens(now: Instant): Int =
        jdbcTemplate.update("delete from agent_oauth_retired_refresh_tokens where expires_at < ?", Timestamp.from(now))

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

    /** 후보를 먼저 잠급니다. 코드 교환이 같은 행을 잠그고 있으면 기다리고, PostgreSQL 이 끝난 행으로 조건을 다시 보아 그사이 토큰이 저장된 기록은 빠집니다. */
    override fun deleteUnexchangedAuthorizations(now: Instant): Int {
        val ids = jdbcTemplate.queryForList(
            "select a.id from oauth2_authorization a where $UNEXCHANGED for update",
            String::class.java,
            Timestamp.from(now),
        )
        if (ids.isEmpty()) return 0
        val delegationIds = jdbcTemplate.queryForList(
            "delete from agent_credentials where oauth_authorization_id in (${placeholders(
                ids,
            )}) returning delegation_id",
            String::class.java,
            *ids.toTypedArray(),
        )
        if (delegationIds.isNotEmpty()) {
            jdbcTemplate.update(
                "delete from agent_delegations where id in (${placeholders(delegationIds)})",
                *delegationIds.toTypedArray(),
            )
        }
        return jdbcTemplate.update(
            "delete from oauth2_authorization where id in (${placeholders(ids)})",
            *ids.toTypedArray(),
        )
    }

    override fun deleteFinishedAuthorizations(expiredBefore: Instant): Int = jdbcTemplate.update(
        """
            delete from oauth2_authorization
            where access_token_value is not null and access_token_expires_at < ?
              and (refresh_token_value is null or refresh_token_expires_at < ?)
        """.trimIndent(),
        Timestamp.from(expiredBefore),
        Timestamp.from(expiredBefore),
    )

    private fun placeholders(values: List<*>) = values.joinToString { "?" }

    private companion object {
        const val UNEXCHANGED = "a.authorization_code_value is not null and a.access_token_value is null " +
            "and a.authorization_code_expires_at < ?"
    }
}
