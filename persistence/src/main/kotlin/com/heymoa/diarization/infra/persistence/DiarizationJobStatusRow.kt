package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.dto.DiarizationJobStatusProjection
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.querydsl.core.annotations.QueryProjection

data class DiarizationJobStatusRow @QueryProjection constructor(
    val jobId: String,
    val stage: DiarizationStage,
    val outcome: DiarizationOutcome?,
) {
    fun toProjection() = DiarizationJobStatusProjection(jobId, stage, outcome)
}
