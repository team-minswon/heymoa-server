package com.heymoa.note.application.dto

import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NoteProjection @QueryProjection constructor(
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
) {
    /**
     * 시작자 컬럼은 left join이라 넷 다 nullable로 내려옵니다. 시작자가 있으면 image를 뺀 셋은
     * 반드시 차 있으므로, 그 판단을 조립하는 쪽마다 반복하지 않고 여기서 한 번만 합니다.
     */
    fun toStarter(): NoteUserInfo? = meetingStartedById?.let { id ->
        NoteUserInfo(
            userId = id,
            name = requireNotNull(meetingStartedByName) { "시작자 이름이 없습니다: userId=$id" },
            email = requireNotNull(meetingStartedByEmail) { "시작자 이메일이 없습니다: userId=$id" },
            image = meetingStartedByImage,
        )
    }
}

data class NoteTimingSnapshot(
    val meetingStartedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
) {
    companion object {
        val EMPTY = NoteTimingSnapshot(null, 0, null)
    }
}
