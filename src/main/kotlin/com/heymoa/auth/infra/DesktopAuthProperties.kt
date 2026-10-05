package com.heymoa.auth.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("auth.desktop")
data class DesktopAuthProperties(val flowTtl: Duration = Duration.ofMinutes(5), val cleanupBatchSize: Int = 500)
