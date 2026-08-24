package com.heymoa.analysis.infra.ai.dto

import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedger

data class CreateAnalysisApiRequest(
    val analysisId: String,
    val noteId: String,
    val callbackUrl: String,
    /**
     * 화자 정보가 얼마나 실렸나 (APP-421). 목적은 품질이 아니라 **담당자 환각 방지**다 —
     * 화자를 모르는 전사에 담당자를 뽑으라고 하면 모델이 지어낸다.
     */
    val speakerState: String,
    val segments: List<SegmentPayload>,
    val candidateLedger: AnalysisCandidateLedger,
)

data class SegmentPayload(
    val segmentId: String,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    /**
     * 연결됐으면 이름, 아니면 라벨(`화자 B`), 분리 전이면 **키를 아예 뺀다.**
     *
     * `null` 을 보내면 ai 쪽에서 문자열 `"null"` 이 프롬프트에 박히는 사고가 난다.
     */
    val speaker: String? = null,
)

data class AnalysisAcceptedApiResponse(val analysisId: String, val status: String)
