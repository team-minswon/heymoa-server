package com.heymoa.note.domain

/** 노트의 서버 권위 회의 생명주기. */
enum class MeetingStatus {
    NOT_STARTED,
    IN_PROGRESS,
    PAUSED,
    ENDED,
}
