package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.dto.GuestLinkPlanProjection
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [GuestLinkPlanProjection] 으로 나간다. */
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
