package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.domain.Note
import com.heymoa.user.application.UserDao
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import org.springframework.stereotype.Component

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
