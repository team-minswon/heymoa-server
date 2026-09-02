package com.heymoa.contextclassification.infra

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "context-classification.outbox-relay")
data class TranscriptAnalysisPublishProperties(val batchSize: Int)
