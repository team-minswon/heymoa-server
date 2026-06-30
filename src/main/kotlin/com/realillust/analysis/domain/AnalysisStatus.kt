package com.realillust.analysis.domain

enum class AnalysisStatus {
    RECEIVED,
    QUEUED,
    PROCESSING,
    SUCCEEDED,
    FAILED,
    CANCELED,
    EXPIRED,
}
