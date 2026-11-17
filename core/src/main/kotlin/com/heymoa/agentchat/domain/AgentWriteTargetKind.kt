package com.heymoa.agentchat.domain

/** id 는 [NOTE]·[NOTE_PARTICIPANTS]·[MEETING_REVIEW]·[SPEAKERS] 가 노트, 나머지는 그 대상 자신의 것입니다(결과 메일은 `mailId`). */
enum class AgentWriteTargetKind {
    NOTE,
    AGENDA,
    NOTE_PARTICIPANTS,
    MEETING_REVIEW,
    REVIEW_ITEM,
    TASK,
    SPEAKERS,
    SEGMENT,
    NOTIFICATION,
    RESULT_MAIL,
}
