package com.heymoa.note.infra.persistence

import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NoteRow @QueryProjection constructor(
    val noteId: String,
    val projectId: String,
    val projectName: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val meetingStatus: MeetingStatus,
    val meetingStartedAt: Instant?,
    val meetingStartedById: String?,
    val meetingStartedByName: String?,
    val meetingStartedByEmail: String?,
    val meetingStartedByImage: String?,
    val sortedAt: Instant,
) {
    fun toStarter(): NoteUserInfo? = meetingStartedById?.let { id ->
        NoteUserInfo(
            userId = id,
            name = requireNotNull(meetingStartedByName) { "시작자 이름이 없습니다: userId=$id" },
            email = requireNotNull(meetingStartedByEmail) { "시작자 이메일이 없습니다: userId=$id" },
            image = meetingStartedByImage,
        )
    }
}
