package com.heymoa.analysis.domain

enum class AnalysisStatus {
    RECEIVED,
    QUEUED,
    PROCESSING,
    SUCCEEDED,
    FAILED,
    CANCELED,
    EXPIRED,
}
