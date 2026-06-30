package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisReceiptResult

sealed interface IdempotencyResult {
    data object Proceed : IdempotencyResult
    data class Replay(val result: AnalysisReceiptResult) : IdempotencyResult
}
