package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.dto.AssignedSpeakerProjection
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [AssignedSpeakerProjection] 으로 나간다. */
data class AssignedSpeakerRow @QueryProjection constructor(
    val speakerLabel: String,
    val participantId: String?,
    val name: String?,
) {
    fun toProjection() = AssignedSpeakerProjection(speakerLabel, participantId, name)
}
