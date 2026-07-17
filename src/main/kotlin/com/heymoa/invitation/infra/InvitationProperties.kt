package com.heymoa.invitation.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "invitation")
data class InvitationProperties(val ttl: Duration, val tokenHashSecret: String)
