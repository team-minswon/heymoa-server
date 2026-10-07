package com.heymoa.workspace.infra.email

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "invitation.email")
data class InvitationEmailProperties(
    val enabled: Boolean = false,
    val from: String = "no-reply@heymoa.app",
    val region: String = "ap-northeast-2",
)
