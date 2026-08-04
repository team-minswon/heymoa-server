package com.heymoa.workspace.application.dto

import java.time.Instant

data class WorkspaceInvitationCreatedEvent(
    val invitationId: String,
    val inviteeEmail: String,
    val workspaceName: String,
    val inviterName: String,
    val token: String,
    val expiresAt: Instant,
) {
    // 토큰 원본이 로그에 새지 않게 한다 — 이벤트가 로깅되더라도 식별자만 남는다
    override fun toString(): String = "WorkspaceInvitationCreatedEvent(invitationId=$invitationId)"
}
