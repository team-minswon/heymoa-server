package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceInvitation
import java.time.Instant

interface WorkspaceInvitationRepository {
    fun save(invitation: WorkspaceInvitation): WorkspaceInvitation

    fun findById(id: String): WorkspaceInvitation?

    fun findByIdForUpdate(id: String): WorkspaceInvitation?

    fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation?

    fun findPendingForUpdate(workspaceId: String, inviteeEmail: String): WorkspaceInvitation?

    /** 수락 전에 워크스페이스를 먼저 잠그려고 잠그지 않고 워크스페이스만 읽는다(PRO-69). */
    fun findWorkspaceIdByTokenDigest(tokenDigest: String): String?

    /** 같은 이유로 id 로 워크스페이스만 읽는다. 엔티티를 싣지 않는다 — 실으면 뒤의 잠금 조회가 그 낡은 스냅샷을 돌려준다. */
    fun findWorkspaceIdById(id: String): String?

    /** 이 워크스페이스의 대기 초대를 만료시키고, 이미 가입자에게 간 초대의 받는 사람 id 를 돌려준다(PRO-69). */
    fun expirePendingByWorkspaceId(workspaceId: String, now: Instant): List<String>

    /**
     * 이 사람(가입자 id 또는 주소)에게 온 대기 초대를 만료시키고, 그 사람에게 온 초대 전부의 받는 주소를 자리표시로 바꾼다(탈퇴, PRO-69,
     * APP-1420). 만료시킨 수를 돌려준다.
     */
    fun expireAndForgetInvitee(userId: String, inviteeEmail: String, now: Instant): Int

    /**
     * [since] 이후 이 사람이 만든 초대 수. 상태를 가리지 않는다 — 발송 전에 취소되면 메일이 안 나가지만, 만든 수를
     * 발송 시도 수로 보고 보수적으로 센다. 발송 시점에 세면 한꺼번에 만드는 것을 못 막는다.
     */
    fun countCreatedByInviterSince(inviterUserId: String, since: Instant): Long

    /** [since] 이후 이 사람이 이 주소로 만든 초대 수. 워크스페이스는 가리지 않는다. */
    fun countCreatedByInviterForInviteeSince(inviterUserId: String, inviteeEmail: String, since: Instant): Long

    /** [since] 이후 이 주소로 만들어진 초대 수. 워크스페이스·초대자를 가리지 않는다. */
    fun countCreatedForInviteeSince(inviteeEmail: String, since: Instant): Long
}
