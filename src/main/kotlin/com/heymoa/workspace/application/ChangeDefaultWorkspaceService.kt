package com.heymoa.workspace.application

import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.dto.ChangeDefaultWorkspaceResult
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ChangeDefaultWorkspaceService(
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String): ChangeDefaultWorkspaceResult {
        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        val user = userRepository.findById(userId) ?: throw UserNotFoundException()
        if (user.defaultWorkspaceId != workspaceId) {
            user.changeDefaultWorkspace(workspaceId)
            userRepository.save(user)
            log.info("기본 워크스페이스 변경 완료: userId={}, workspaceId={}", userId, workspaceId)
        } else {
            log.debug("기본 워크스페이스 변경 생략: userId={}, workspaceId={}, reason=ALREADY_DEFAULT", userId, workspaceId)
        }
        return ChangeDefaultWorkspaceResult(workspaceId)
    }
}
