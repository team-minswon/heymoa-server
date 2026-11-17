package com.heymoa.proposal.infra

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "transcript-analysis.publish")
data class TranscriptAnalysisPublishProperties(val batchSize: Int, val kick: Boolean = true)
