package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("alerts.new-workspace")
data class NewWorkspaceAlertProperties(
    val enabled: Boolean = true,
    val window: Duration = Duration.ofDays(7),
    val excludeUserIds: List<String> = emptyList(),
)
