package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.domain.Note
import com.heymoa.user.application.UserDao
import org.springframework.stereotype.Component

/** 회의 시작자 유저 정보를 조회하는 재사용 컴포넌트 (Service → Handler → Dao 단방향 흐름). */
@Component
class MeetingStarterHandler(private val userDao: UserDao) {
    fun resolve(note: Note): NoteUserInfo? = note.meetingStartedById?.let { starterId ->
        userDao.findCurrentUserInfo(starterId)?.let { NoteUserInfo(it.userId, it.name, it.email, it.image) }
    }
}
