package com.heymoa.contextclassification.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize

@ConfigurationProperties(prefix = "context-classification.apply")
data class TranscriptAnalysisApplyProperties(val metadataMaxSize: DataSize)
