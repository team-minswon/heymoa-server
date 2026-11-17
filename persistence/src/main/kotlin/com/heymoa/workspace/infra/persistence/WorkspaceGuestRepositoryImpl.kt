package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.domain.WorkspaceGuest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class WorkspaceGuestRepositoryImpl(private val workspaceGuestJpaRepository: WorkspaceGuestJpaRepository) :
    WorkspaceGuestRepository {
    override fun save(guest: WorkspaceGuest): WorkspaceGuest {
        val entity = guest.id
            ?.let { id -> requireNotNull(workspaceGuestJpaRepository.findByIdOrNull(id)) { "임시 참여자가 없습니다: id=$id" } }
            ?.also { it.reflect(guest) }
            ?: WorkspaceGuestEntity.from(guest)
        return workspaceGuestJpaRepository.save(entity).toDomain()
    }

    override fun findById(guestId: String): WorkspaceGuest? =
        workspaceGuestJpaRepository.findByIdOrNull(guestId)?.toDomain()

    override fun findAllByIdIn(guestIds: Collection<String>): List<WorkspaceGuest> =
        workspaceGuestJpaRepository.findAllById(guestIds).map { it.toDomain() }

    override fun findByIdForUpdate(guestId: String): WorkspaceGuest? =
        workspaceGuestJpaRepository.findByIdForUpdate(guestId)?.toDomain()

    override fun findAllByWorkspaceIdAndIdIn(workspaceId: String, guestIds: Collection<String>): List<WorkspaceGuest> =
        workspaceGuestJpaRepository.findAllByWorkspaceIdAndIdIn(workspaceId, guestIds).map { it.toDomain() }

    override fun findAllByWorkspaceIdAndIdInForUpdate(
        workspaceId: String,
        guestIds: Collection<String>,
    ): List<WorkspaceGuest> = workspaceGuestJpaRepository.findAllByWorkspaceIdAndIdInForUpdate(workspaceId, guestIds)
        .map { it.toDomain() }

    override fun delete(guest: WorkspaceGuest) {
        guest.id?.let(workspaceGuestJpaRepository::deleteById)
    }
}
