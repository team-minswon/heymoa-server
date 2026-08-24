package com.heymoa.agentcontext.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "internal-transcript-sync")
data class InternalTranscriptSyncProperties(val recentlyEndedWindow: Duration)
