package com.heymoa.workspace.application

import com.heymoa.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Component

/**
 * 워크스페이스 안에서 사람 이름을 읽는 한 자리(APP-1204). 표시 이름이 있으면 그것, 없으면 계정 이름입니다.
 * 워크스페이스 밖(로그인·계정 설정·문의)은 계정 이름을 그대로 쓰므로 여기를 거치지 않습니다.
 */
@Component
class WorkspaceMemberNameHandler(private val workspaceMemberQueryDao: WorkspaceMemberQueryDao) {
    fun requireName(workspaceId: String, userId: String): String =
        workspaceMemberQueryDao.findNames(workspaceId, listOf(userId))[userId] ?: throw UserNotFoundException()

    /** 계정이 없는 id 는 결과에서 빠집니다. */
    fun namesOf(workspaceId: String, userIds: Collection<String>): Map<String, String> =
        workspaceMemberQueryDao.findNames(workspaceId, userIds.toSet())
}
