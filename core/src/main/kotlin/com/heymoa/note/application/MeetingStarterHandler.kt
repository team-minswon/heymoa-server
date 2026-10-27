package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.domain.Note
import com.heymoa.user.application.UserDao
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import org.springframework.stereotype.Component

/**
 * 회의 시작자 유저 정보를 조회하는 재사용 컴포넌트 (Service → Handler → Dao 단방향 흐름).
 * 이름은 그 노트의 워크스페이스에서 보이는 이름이다(APP-1204).
 */
@Component
class MeetingStarterHandler(private val userDao: UserDao, private val memberNames: WorkspaceMemberNameHandler) {
    fun languageOf(userId: String) = userDao.findCurrentUserInfo(userId)?.language

    fun resolve(note: Note, workspaceId: String): NoteUserInfo? = note.meetingStartedById?.let { starterId ->
        userDao.findCurrentUserInfo(starterId)?.let {
            val name = memberNames.namesOf(workspaceId, listOf(starterId))[starterId] ?: it.name
            NoteUserInfo(it.userId, name, it.email, it.image)
        }
    }
}
