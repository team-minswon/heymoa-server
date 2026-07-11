package com.heymoa.workspace.application

import com.heymoa.workspace.domain.Workspace
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceService(private val workspaceRepository: WorkspaceRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(id: String): Workspace? = workspaceRepository.findById(id)
}
