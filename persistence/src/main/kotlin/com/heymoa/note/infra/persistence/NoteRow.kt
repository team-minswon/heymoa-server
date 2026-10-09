package com.heymoa.note.infra.persistence

import com.heymoa.note.application.dto.NoteUserInfo
import com.heymoa.note.domain.MeetingStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. 포트로 나가지 않고 [NoteQueryDaoImpl] 이 목록 투영으로 조립한다. */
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
    /** 이 행을 정렬한 SQL 의 정렬 키. 커서는 조립 시점에 다시 읽은 값이 아니라 이 값으로 만든다. */
    val sortedAt: Instant,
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
