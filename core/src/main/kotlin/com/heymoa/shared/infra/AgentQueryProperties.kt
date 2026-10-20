package com.heymoa.shared.infra

import jakarta.validation.constraints.Min
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated

@Validated
@ConfigurationProperties(prefix = "agent-query")
data class AgentQueryProperties(
    @field:Min(1) val defaultLimit: Int = 12,
    @field:Min(1) val maxLimit: Int = 100,
    @field:Min(1) val maxCandidates: Int = 300,
    @field:Min(1) val transcriptPageSize: Int = 300,
    @field:Min(1) val evidencePageSize: Int = 100,
    @field:Min(1) val maxNodes: Int = 300,
    @field:Min(1) val maxRelationQueries: Int = 30,
    @field:Min(1) val maxTraversalMillis: Long = 5_000,
) {
    init {
        require(defaultLimit <= maxLimit)
        require(maxLimit < Int.MAX_VALUE && transcriptPageSize < Int.MAX_VALUE && evidencePageSize < Int.MAX_VALUE)
    }
}
