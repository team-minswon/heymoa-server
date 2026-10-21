package com.heymoa.note.application.dto

import java.time.Instant

/**
 * 후속 행이 아직 없는 중지 한 번. 노트가 `PAUSED` 이고 열린 세션이 없으며 녹음이 시작된 세션이 있는 노트의 마지막 녹음 세션이다.
 * 허용 목록·시험 워크스페이스·발화 기준·`eligible_since` 는 아직 거르지 않았다(시험 모드가 그 분포를 센다).
 */
data class PausedMeetingCandidate(
    val noteId: String,
    val workspaceId: String,
    val pauseSessionId: String,
    val pausedAt: Instant,
    /** 그 세션 시작자, 없으면 회의 시작자. */
    val recipientUserId: String?,
    val utteranceCount: Long,
    /**
     * 회의 시작자가 지금 그 워크스페이스 멤버인가. 분석 요청자 조건의 근사다 — 요청자를 현재 멤버로 풀어 주는 해석기(APP-1306)가
     * 생기면 그것으로 바꾼다.
     */
    val starterIsMember: Boolean,
)

data class NewPausedMeetingFollowup(
    val noteId: String,
    val pauseSessionId: String,
    val pausedAt: Instant,
    val recipientUserId: String?,
    val reminderDueAt: Instant,
    val baseAutoEndDueAt: Instant,
)

/** 이미 녹음이 시작된 세션이 끝난 시각과, 같은 노트에서 그다음 녹음이 시작된 시각(없으면 null). 재개 충돌률을 센다. */
data class PauseResumeGap(val pausedAt: Instant, val resumedAt: Instant?)

/** 기한이 지났는데 접수되지 않은 리마인더 행. [oldestDueAt] 은 그중 가장 오래 기다린 행의 처음 도래 시각이다. */
data class FollowupBacklog(val overdueCount: Long, val oldestDueAt: Instant?)

/** 한 틱의 결과. [eligible] 은 행을 만들(시험 모드면 만들었을) 후보 수, [excluded] 는 후보에서 뺀 사유별 수다. */
data class PausedMeetingFollowupScan(
    val ran: Boolean,
    val dryRun: Boolean,
    val eligible: Int,
    val created: Int,
    val superseded: Int,
    val excluded: Map<String, Long>,
) {
    companion object {
        val OFF = PausedMeetingFollowupScan(false, false, 0, 0, 0, emptyMap())
    }
}

/** 실행 직전에 읽은 운영 플래그. 표에 행이 없는 값은 설정의 기본값이다. */
data class FollowupFlags(
    val reminderProduce: Boolean,
    val reminderConsume: Boolean,
    val autoEndExecute: Boolean,
    val eligibleSince: Instant?,
)
