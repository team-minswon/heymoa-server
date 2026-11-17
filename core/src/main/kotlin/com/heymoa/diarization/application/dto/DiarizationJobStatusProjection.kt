package com.heymoa.diarization.application.dto

import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage

data class DiarizationJobStatusProjection(
    val jobId: String,
    val stage: DiarizationStage,
    val outcome: DiarizationOutcome?,
)
