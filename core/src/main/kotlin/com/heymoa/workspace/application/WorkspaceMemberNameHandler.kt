package com.heymoa.workspace.application

import com.heymoa.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Component

@Component
class WorkspaceMemberNameHandler(private val workspaceMemberQueryDao: WorkspaceMemberQueryDao) {
    fun requireName(workspaceId: String, userId: String): String =
        workspaceMemberQueryDao.findNames(workspaceId, listOf(userId))[userId] ?: throw UserNotFoundException()

    fun namesOf(workspaceId: String, userIds: Collection<String>): Map<String, String> =
        workspaceMemberQueryDao.findNames(workspaceId, userIds.toSet())
}
