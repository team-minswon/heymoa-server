package com.heymoa.workspace.application

import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.dto.ChangeDefaultWorkspaceResult
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ChangeDefaultWorkspaceService(
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    @Transactional
    operator fun invoke(userId: String, workspaceId: String): ChangeDefaultWorkspaceResult {
        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        val user = userRepository.findById(userId) ?: throw UserNotFoundException()
        if (user.defaultWorkspaceId != workspaceId) {
            user.changeDefaultWorkspace(workspaceId)
            userRepository.save(user)
        }
        return ChangeDefaultWorkspaceResult(workspaceId)
    }
}
