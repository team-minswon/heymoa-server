package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.dto.GuestLinkPlanProjection
import com.querydsl.core.annotations.QueryProjection

data class GuestLinkPlanRow @QueryProjection constructor(
    val noteId: String,
    val noteTitle: String,
    val guestParticipantId: String,
    val guestHasSpeaker: Boolean,
    val accountParticipantId: String?,
) {
    fun toProjection(): GuestLinkPlanProjection = GuestLinkPlanProjection(
        noteId = noteId,
        noteTitle = noteTitle,
        guestParticipantId = guestParticipantId,
        guestHasSpeaker = guestHasSpeaker,
        accountParticipantId = accountParticipantId,
    )
}
