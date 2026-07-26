package com.heymoa.analysis.infra.ai.dto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties

/**
 * heymoa-ai가 4xx와 함께 돌려주는 오류 본문이다 (계약 `ErrorResponse`).
 * 그대로 잡에 남겨 유저가 "타임아웃"이 아니라 진짜 이유를 보게 한다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class AnalysisErrorApiResponse(val code: String?, val message: String?)
