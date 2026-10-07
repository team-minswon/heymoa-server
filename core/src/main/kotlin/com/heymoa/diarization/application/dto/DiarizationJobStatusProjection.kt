package com.heymoa.diarization.application.dto

import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.querydsl.core.annotations.QueryProjection

/** 화자 패널이 잡에서 쓰는 전부. `mappings` 는 안 읽는다 (APP-682). */
data class DiarizationJobStatusProjection @QueryProjection constructor(
    val jobId: String,
    val stage: DiarizationStage,
    val outcome: DiarizationOutcome?,
)
