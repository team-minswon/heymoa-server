package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("auth.desktop")
data class DesktopAuthProperties(
    val flowTtl: Duration = Duration.ofMinutes(5),
    val cleanupBatchSize: Int = 500,
    val cleanupMaxBatches: Int = 10,
    val cleanupBudget: Duration = Duration.ofSeconds(5),
    val admissionWindow: Duration = Duration.ofMinutes(1),
    val admissionPerIp: Int = 10,
    val admissionGlobal: Int = 300,
) {
    init {
        require(cleanupBatchSize > 0 && cleanupMaxBatches > 0 && !cleanupBudget.isNegative && !cleanupBudget.isZero)
        require(admissionWindow.toMillis() > 0 && admissionPerIp > 0 && admissionGlobal > 0)
    }
}
