package com.heymoa.workspace.domain

import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import java.time.Instant

class WorkspaceInvitation private constructor(
    val id: String?,
    val workspaceId: String,
    val inviterUserId: String,
    inviteeUserId: String?,
    val inviteeEmail: String,
    tokenDigest: String,
    val expiresAt: Instant,
    val role: WorkspaceMemberRole,
    status: WorkspaceInvitationStatus,
    emailSentAt: Instant?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var tokenDigest: String = tokenDigest
        private set

    var inviteeUserId: String? = inviteeUserId
        private set

    var status: WorkspaceInvitationStatus = status
        private set

    /** 메일이 실제로 나간 시각입니다. Standard 큐는 같은 메시지를 두 번 배달할 수 있어 이 값이 중복 발송을 막습니다. */
    var emailSentAt: Instant? = emailSentAt
        private set

    fun accept() = transitionTo(WorkspaceInvitationStatus.ACCEPTED)

    fun decline() = transitionTo(WorkspaceInvitationStatus.DECLINED)

    fun cancel() = transitionTo(WorkspaceInvitationStatus.CANCELED)

    fun expire() = transitionTo(WorkspaceInvitationStatus.EXPIRED)

    fun isExpired(now: Instant): Boolean = now.isAfter(expiresAt)

    fun requirePendingAt(now: Instant) {
        if (status == WorkspaceInvitationStatus.PENDING && isExpired(now)) {
            expire()
            throw InvitationExpiredException()
        }
        if (status != WorkspaceInvitationStatus.PENDING) {
            throw InvitationNotPendingException()
        }
    }

    fun markEmailSent(now: Instant) {
        check(status == WorkspaceInvitationStatus.PENDING) { "PENDING 상태의 초대만 처리할 수 있습니다." }
        emailSentAt = now
    }

    fun reissueToken(digest: String) {
        check(status == WorkspaceInvitationStatus.PENDING) { "PENDING 상태의 초대만 처리할 수 있습니다." }
        tokenDigest = digest
    }

    fun assignInvitee(userId: String) {
        check(status == WorkspaceInvitationStatus.PENDING) { "PENDING 상태의 초대만 처리할 수 있습니다." }
        check(inviteeUserId == null) { "이미 초대 대상 사용자가 연결되어 있습니다." }
        inviteeUserId = userId
    }

    private fun transitionTo(next: WorkspaceInvitationStatus) {
        check(status == WorkspaceInvitationStatus.PENDING) { "PENDING 상태의 초대만 처리할 수 있습니다." }
        status = next
    }

    companion object {
        fun normalizeEmail(value: String): String = value.trim().lowercase()

        fun create(
            workspaceId: String,
            inviterUserId: String,
            inviteeUserId: String?,
            inviteeEmail: String,
            tokenDigest: String,
            expiresAt: Instant,
            role: WorkspaceMemberRole,
        ): WorkspaceInvitation {
            require(inviterUserId != inviteeUserId) { "자기 자신을 초대할 수 없습니다." }
            return WorkspaceInvitation(
                id = null,
                workspaceId = workspaceId,
                inviterUserId = inviterUserId,
                inviteeUserId = inviteeUserId,
                inviteeEmail = normalizeEmail(inviteeEmail),
                tokenDigest = tokenDigest,
                expiresAt = expiresAt,
                role = role,
                status = WorkspaceInvitationStatus.PENDING,
                emailSentAt = null,
                createdAt = null,
                updatedAt = null,
            )
        }

        fun restore(
            id: String,
            workspaceId: String,
            inviterUserId: String,
            inviteeUserId: String?,
            inviteeEmail: String,
            tokenDigest: String,
            expiresAt: Instant,
            role: WorkspaceMemberRole,
            status: WorkspaceInvitationStatus,
            emailSentAt: Instant?,
            createdAt: Instant,
            updatedAt: Instant,
        ) = WorkspaceInvitation(
            id,
            workspaceId,
            inviterUserId,
            inviteeUserId,
            inviteeEmail,
            tokenDigest,
            expiresAt,
            role,
            status,
            emailSentAt,
            createdAt,
            updatedAt,
        )
    }
}
