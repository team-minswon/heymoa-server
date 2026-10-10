package com.heymoa.agentchat.domain

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus

/**
 * 턴을 만든 순간 범위 노트가 어떤 상태였나. 필드 이름은 ai 요청 계약(`noteStates`)과 같습니다 — 그대로 직렬화해 싣습니다.
 */
data class NoteState(
    val noteId: String,
    val meetingStatus: MeetingStatus,
    val analysisFlowStatus: MeetingAnalysisFlowStatus,
)
