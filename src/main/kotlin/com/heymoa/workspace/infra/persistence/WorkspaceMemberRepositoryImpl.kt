package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMember
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class WorkspaceMemberRepositoryImpl(private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository) :
    WorkspaceMemberRepository {
    override fun findById(id: String): WorkspaceMember? = workspaceMemberJpaRepository.findByIdOrNull(id)
}
