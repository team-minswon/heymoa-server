package com.heymoa.proposal.infra

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "transcript-analysis.snapshot")
data class TranscriptAnalysisSnapshotProperties(val maxContextSegments: Int, val maxContextCodePoints: Int)
