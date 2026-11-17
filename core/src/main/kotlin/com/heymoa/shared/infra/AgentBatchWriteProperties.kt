package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("agent-chat.batch-write")
data class AgentBatchWriteProperties(val maxItems: Int = 50)
