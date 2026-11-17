package com.heymoa.workspace.application.dto

data class GuestLinkPlanProjection(
    val noteId: String,
    val noteTitle: String,
    val guestParticipantId: String,
    val guestHasSpeaker: Boolean,
    /** 같은 회의에 이미 있는 그 계정의 참여 기록입니다. 없으면 `null` 이고 병합이 아니라 전환입니다. */
    val accountParticipantId: String?,
)
