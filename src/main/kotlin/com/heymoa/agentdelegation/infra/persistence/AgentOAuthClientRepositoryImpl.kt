package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentOAuthClientRepository
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

/** SAS 표는 엔티티가 없어 `JdbcTemplate` 으로 지운다. 인가 기록 유무는 `registered_client_id` 인덱스로 본다. */
@Repository
class AgentOAuthClientRepositoryImpl(private val jdbcTemplate: JdbcTemplate) : AgentOAuthClientRepository {
    override fun deleteUnusedIssuedBefore(issuedBefore: Instant): Int = jdbcTemplate.update(
        """
            delete from oauth2_registered_client c
            where c.client_id_issued_at < ?
              and not exists (select 1 from oauth2_authorization a where a.registered_client_id = c.id)
        """.trimIndent(),
        Timestamp.from(issuedBefore),
    )
}
