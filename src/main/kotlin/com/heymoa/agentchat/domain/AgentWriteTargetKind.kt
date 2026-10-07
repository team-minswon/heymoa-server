package com.heymoa.agentchat.domain

/**
 * 에이전트 쓰기가 바꾼 것의 종류입니다. 응답의 `target` 에 실려 ai(APP-929)와 web(APP-930)이 무엇을 다시 그릴지 압니다.
 * id 는 [NOTE]·[NOTE_PARTICIPANTS]·[MEETING_REVIEW]·[SPEAKERS] 가 노트, 나머지는 그 대상 자신의 것입니다(결과 메일은 `mailId`).
 */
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
