package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "invitation.rate-limit")
data class InvitationRateLimitProperties(
    val perInviter: Int = 30,
    val perInviterInvitee: Int = 3,
    val perInvitee: Int = 10,
    val window: Duration = Duration.ofDays(1),
) {
    fun isExceeded(byInviter: Long, byInviterForInvitee: Long, forInvitee: Long): Boolean =
        byInviter >= perInviter || byInviterForInvitee >= perInviterInvitee || forInvitee >= perInvitee
}
