package com.heymoa.agentdelegation.application.dto

import com.heymoa.note.domain.MeetingStatus

/** 외부 에이전트가 열 수 있는 화면. 제품 정의 「화면 열기」의 네 화면이다. */
enum class AgentScreen {
    /** 프로젝트의 회의 준비·녹음 동의. 노트는 사람이 시작을 눌러야 생긴다. */
    NEW_MEETING,

    /** 진행 중인 회의의 기록·공동 Viewer. */
    LIVE_MEETING,

    /** 항목의 근거 발화 위치. */
    EVIDENCE,

    /** 끝난 회의의 최종 검토. */
    REVIEW,
}

/** [AgentScreen.NEW_MEETING] 은 [projectId], 나머지는 [meetingId], [AgentScreen.EVIDENCE] 는 [evidenceId] 도 필요하다. */
data class AgentScreenRequest(
    val screen: AgentScreen,
    val projectId: String? = null,
    val meetingId: String? = null,
    val evidenceId: String? = null,
)

sealed interface AgentScreenResult {
    /** 열 수 있다. 주소는 부르는 쪽이 만든다. */
    data class Ready(val projectId: String, val meetingId: String?, val evidenceId: String?) : AgentScreenResult

    /** 대상은 있지만 지금 그 화면을 열 상태가 아니다 — 진행 중이 아닌 회의의 기록, 끝나지 않은 회의의 검토. */
    data class Unavailable(val meetingStatus: MeetingStatus) : AgentScreenResult
}
