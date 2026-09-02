package com.heymoa.contextclassification.infra

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "context-classification.snapshot")
data class TranscriptAnalysisSnapshotProperties(val maxContextSegments: Int, val maxContextCodePoints: Int)
