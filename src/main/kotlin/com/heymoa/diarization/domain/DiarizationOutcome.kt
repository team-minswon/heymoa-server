package com.heymoa.diarization.domain

/**
 * 화자 분리가 **어떻게 끝났나** (APP-419). 진행 단계([DiarizationStage])와 다른 축이다.
 *
 * `AWAITING_REVIEW + FAILED` 가 **정상 조합**이다 — 업체가 실패해도 확인 대기까지는
 * 가야 하고, 그래야 화자 없이도 흐름이 끝난다.
 */
enum class DiarizationOutcome {
    SUCCEEDED,
    FAILED,
}
