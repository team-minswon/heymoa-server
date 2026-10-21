package com.heymoa.note.application.dto

import java.time.Instant

data class NoteTimingSnapshot(
    val meetingStartedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    /** 실제로 녹음이 시작된 마지막 세션의 `ended_at`. 중지 노트의 중지 시각이다(목록 `pausedAt` 과 같은 정의). */
    val lastRecordedEndedAt: Instant? = null,
) {
    companion object {
        val EMPTY = NoteTimingSnapshot(null, 0, null)
    }
}
