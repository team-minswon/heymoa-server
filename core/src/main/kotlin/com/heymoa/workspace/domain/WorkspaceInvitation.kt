package com.heymoa.workspace.domain

import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import java.time.Instant

/**
 * 워크스페이스 초대. 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `WorkspaceInvitationEntity` 가 한다(APP-997).
 * [id] 와 감사 시각은 저장 전에는 null 이고 저장소의 `save` 가 돌려준 인스턴스에 채워진다. 상태 전이는 변경 감지로 저장되지
 * 않으니 바꾼 서비스가 `save` 를 명시한다.
 */
class WorkspaceInvitation private constructor(
    val id: String?,
    val workspaceId: String,
    val inviterUserId: String,
    inviteeUserId: String?,
    /** 저장 값은 [normalizeEmail] 을 지난다. */
    val inviteeEmail: String,
    tokenDigest: String,
    val expiresAt: Instant,
    val role: WorkspaceMemberRole,
    status: WorkspaceInvitationStatus,
    emailSentAt: Instant?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    /**
     * **발송 직전에 다시 쓴다.** 평문 토큰은 링크에만 존재하고 DB 에는 digest 만 남으므로,
     * 발송을 나중에 하는 쪽이 링크를 재구성할 방법이 없다 -- 그래서 보내는 쪽이 발급한다.
     * 재시도하면 새 토큰이 나가고 앞 링크는 죽는다. 마지막 메일만 유효한 것이 맞다.
     */
    var tokenDigest: String = tokenDigest
        private set

    // 미가입자 초대는 null로 시작해 토큰 수락 시점에 연결된다
    var inviteeUserId: String? = inviteeUserId
        private set

    var status: WorkspaceInvitationStatus = status
        private set

    /**
     * 메일이 실제로 나간 시각. **중복 수신을 막는 유일한 근거다.**
     *
     * [status] 로는 못 막는다 -- 메일을 보내도 초대는 `PENDING` 이고 그게 맞다(아직 아무도
     * 수락 안 했다). Standard 큐는 같은 메시지를 두 번 배달하는 것이 정상이라, 이 값이 없으면
     * 소비자가 토큰을 두 번 재발급해서 **먼저 간 메일의 링크가 죽는다.**
     */
    var emailSentAt: Instant? = emailSentAt
        private set

    fun accept() = transitionTo(WorkspaceInvitationStatus.ACCEPTED)

    fun decline() = transitionTo(WorkspaceInvitationStatus.DECLINED)

    fun cancel() = transitionTo(WorkspaceInvitationStatus.CANCELED)

    fun expire() = transitionTo(WorkspaceInvitationStatus.EXPIRED)

    fun isExpired(now: Instant): Boolean = now.isAfter(expiresAt)

    /**
     * 대기 중인 초대만 통과시킨다. 만료된 PENDING은 EXPIRED로 전이시킨 뒤 거절한다.
     *
     * 호출부는 `@Transactional(noRollbackFor = [InvitationExpiredException::class])`를 유지하고, 던져진 뒤에는 모델이
     * 영속 컨텍스트에 안 붙어 있으니 **`save` 를 해야** 그 전이가 커밋된다 — 서비스는
     * `WorkspaceInvitationPendingHandler` 로 부른다.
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

    /**
     * **SES 가 성공으로 돌아온 뒤에만 부른다.** 보내기 전에 찍으면 실패한 메일이 보낸 것으로
     * 남아 재배달이 와도 안 나간다.
     */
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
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
