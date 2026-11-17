package com.heymoa.shared.domain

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
