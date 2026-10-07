package com.heymoa.shared.domain

/** 전사 분석 적용 구간이 밖으로 내보내는 상태입니다. REST 응답과 노트 토픽 메시지가 같은 값을 씁니다. */
enum class TranscriptAnalysisApplyStatus {
    APPLIED,
    PARTIAL_RECORDED,
    ;

    companion object {
        fun from(status: TranscriptAnalysisRunStatus): TranscriptAnalysisApplyStatus = when (status) {
            TranscriptAnalysisRunStatus.APPLIED -> APPLIED
            TranscriptAnalysisRunStatus.PARTIAL_RECORDED -> PARTIAL_RECORDED
            else -> error("적용 구간에 노출할 수 없는 상태입니다: $status")
        }
    }
}
