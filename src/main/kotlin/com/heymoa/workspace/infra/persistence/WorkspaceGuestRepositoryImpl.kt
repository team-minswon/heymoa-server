package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.domain.WorkspaceGuest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class WorkspaceGuestRepositoryImpl(private val workspaceGuestJpaRepository: WorkspaceGuestJpaRepository) :
    WorkspaceGuestRepository {
    override fun save(guest: WorkspaceGuest): WorkspaceGuest = workspaceGuestJpaRepository.save(guest)

    override fun findById(guestId: String): WorkspaceGuest? = workspaceGuestJpaRepository.findByIdOrNull(guestId)

    override fun findAllByIdIn(guestIds: Collection<String>): List<WorkspaceGuest> =
        workspaceGuestJpaRepository.findAllById(guestIds)

    override fun findByIdForUpdate(guestId: String): WorkspaceGuest? =
        workspaceGuestJpaRepository.findByIdForUpdate(guestId)

    override fun findAllByWorkspaceIdAndIdIn(workspaceId: String, guestIds: Collection<String>): List<WorkspaceGuest> =
        workspaceGuestJpaRepository.findAllByWorkspaceIdAndIdIn(workspaceId, guestIds)

    override fun findAllByWorkspaceIdAndIdInForUpdate(
        workspaceId: String,
        guestIds: Collection<String>,
    ): List<WorkspaceGuest> = workspaceGuestJpaRepository.findAllByWorkspaceIdAndIdInForUpdate(workspaceId, guestIds)

    override fun delete(guest: WorkspaceGuest) = workspaceGuestJpaRepository.delete(guest)
}
