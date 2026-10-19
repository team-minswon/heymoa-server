package com.heymoa.agentcontext.application.dto

/** 라벨·노트 참여 기록·계정·손님 ID는 서로 다른 식별자입니다. 이름으로 합치지 않습니다. */
data class AgentSpeaker(
    val label: String?,
    val participantId: String?,
    val userId: String?,
    val guestId: String?,
    val name: String?,
)
