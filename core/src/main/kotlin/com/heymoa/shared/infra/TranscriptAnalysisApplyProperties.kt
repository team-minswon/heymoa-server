package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize

@ConfigurationProperties(prefix = "transcript-analysis.apply")
data class TranscriptAnalysisApplyProperties(val metadataMaxSize: DataSize)
