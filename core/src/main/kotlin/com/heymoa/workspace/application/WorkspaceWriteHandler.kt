package com.heymoa.workspace.application

import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceGuest
import com.heymoa.workspace.domain.WorkspaceMember
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class WorkspaceWriteHandler(
    private val workspaces: WorkspaceRepository,
    private val members: WorkspaceMemberRepository,
    private val guests: WorkspaceGuestRepository,
    private val invitations: WorkspaceInvitationRepository,
) {
    fun save(workspace: Workspace): Workspace = workspaces.save(workspace)

    fun addMember(member: WorkspaceMember): WorkspaceMember = members.save(member)

    fun flushMembers() = members.flush()

    fun addGuest(guest: WorkspaceGuest): WorkspaceGuest = guests.save(guest)

    fun expireAndForgetInvitee(userId: String, inviteeEmail: String, now: Instant): Int =
        invitations.expireAndForgetInvitee(userId, inviteeEmail, now)
}
