package com.heymoa.workspace.application

import java.time.Instant

data class InvitationEmail(
    val invitationId: String,
    val to: String,
    val workspaceName: String,
    val inviterName: String,
    val acceptUrl: String,
    val expiresAt: Instant,
)

interface SendInvitationEmailHandler {
    fun send(email: InvitationEmail)
}
