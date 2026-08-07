package com.heymoa.workspace.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "workspace_invitations")
class WorkspaceInvitation private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val inviterUserId: String,
    inviteeUserId: String?,
    inviteeEmail: String,
    @Column(length = 64, nullable = false, updatable = false)
    val tokenDigest: String,
    @Column(nullable = false, updatable = false)
    val expiresAt: Instant,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val role: WorkspaceMemberRole,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 255, nullable = false, updatable = false)
    val inviteeEmail: String = normalizeEmail(inviteeEmail)

    // 미가입자 초대는 null로 시작해 토큰 수락 시점에 연결된다
    @Column(length = 13)
    var inviteeUserId: String? = inviteeUserId
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: WorkspaceInvitationStatus = WorkspaceInvitationStatus.PENDING
        protected set

    fun accept() = transitionTo(WorkspaceInvitationStatus.ACCEPTED)

    fun decline() = transitionTo(WorkspaceInvitationStatus.DECLINED)

    fun cancel() = transitionTo(WorkspaceInvitationStatus.CANCELED)

    fun expire() = transitionTo(WorkspaceInvitationStatus.EXPIRED)

    fun isExpired(now: Instant): Boolean = now.isAfter(expiresAt)

    /**
     * 대기 중인 초대만 통과시킨다. 만료된 PENDING은 EXPIRED로 전이시킨 뒤 거절한다.
     *
     * 호출부는 `@Transactional(noRollbackFor = [InvitationExpiredException::class])`를 유지해야
     * 그 전이가 커밋된다 — 지우면 만료 전이가 롤백된다.
     */
    fun requirePendingAt(now: Instant) {
        if (status == WorkspaceInvitationStatus.PENDING && isExpired(now)) {
            expire()
            throw InvitationExpiredException()
        }
        if (status != WorkspaceInvitationStatus.PENDING) {
            throw InvitationNotPendingException()
        }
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
        /**
         * 초대 이메일의 정규화 규칙. 저장 값과 조회 키, 수락 시 대조가 모두 이 한 벌을 지납니다.
         *
         * 대소문자만 다른 값이 들어오면 예외도 로그도 없이 수락이 실패하므로,
         * 이메일로 초대를 찾거나 대조하는 쪽도 이 함수를 통과시키세요.
         */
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
                workspaceId = workspaceId,
                inviterUserId = inviterUserId,
                inviteeUserId = inviteeUserId,
                inviteeEmail = inviteeEmail,
                tokenDigest = tokenDigest,
                expiresAt = expiresAt,
                role = role,
            )
        }
    }
}
