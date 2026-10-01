package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceInvitation
import java.time.Instant

interface WorkspaceInvitationRepository {
    fun save(invitation: WorkspaceInvitation): WorkspaceInvitation

    fun findById(id: String): WorkspaceInvitation?

    fun findByIdForUpdate(id: String): WorkspaceInvitation?

    fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation?

    fun findPendingForUpdate(workspaceId: String, inviteeEmail: String): WorkspaceInvitation?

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
