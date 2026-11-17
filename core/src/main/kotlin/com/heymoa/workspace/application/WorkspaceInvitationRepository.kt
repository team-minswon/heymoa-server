package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceInvitation
import java.time.Instant

interface WorkspaceInvitationRepository {
    fun save(invitation: WorkspaceInvitation): WorkspaceInvitation

    fun findById(id: String): WorkspaceInvitation?

    fun findByIdForUpdate(id: String): WorkspaceInvitation?

    fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation?

    fun findPendingForUpdate(workspaceId: String, inviteeEmail: String): WorkspaceInvitation?

    fun findWorkspaceIdByTokenDigest(tokenDigest: String): String?

    /** id 로 워크스페이스만 읽습니다. 엔티티를 실으면 뒤의 잠금 조회가 그 낡은 스냅샷을 돌려줍니다. */
    fun findWorkspaceIdById(id: String): String?

    fun expirePendingByWorkspaceId(workspaceId: String, now: Instant): List<String>

    fun expireAndForgetInvitee(userId: String, inviteeEmail: String, now: Instant): Int

    fun countCreatedByInviterSince(inviterUserId: String, since: Instant): Long

    fun countCreatedByInviterForInviteeSince(inviterUserId: String, inviteeEmail: String, since: Instant): Long

    fun countCreatedForInviteeSince(inviteeEmail: String, since: Instant): Long
}
