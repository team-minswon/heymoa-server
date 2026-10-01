package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceInvitation
import java.time.Instant

interface WorkspaceInvitationRepository {
    fun save(invitation: WorkspaceInvitation): WorkspaceInvitation

    fun findById(id: String): WorkspaceInvitation?

    fun findByIdForUpdate(id: String): WorkspaceInvitation?

    fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation?

    fun findPendingForUpdate(workspaceId: String, inviteeEmail: String): WorkspaceInvitation?

    /** [since] 이후 이 사람이 만든 초대 수. 상태를 가리지 않는다 — 취소된 것도 메일은 나갔다. */
    fun countCreatedByInviterSince(inviterUserId: String, since: Instant): Long

    /** [since] 이후 이 주소로 만들어진 초대 수. 워크스페이스·초대자를 가리지 않는다. */
    fun countCreatedForInviteeSince(inviteeEmail: String, since: Instant): Long
}
