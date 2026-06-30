package com.realillust.inspection.presentation.dto

import com.realillust.inspection.application.dto.InspectionReceiptResult

data class InspectionReceiptResponse(
    val inspectionId: String,
    val status: String,
)

fun InspectionReceiptResult.toResponse(): InspectionReceiptResponse = InspectionReceiptResponse(
    inspectionId = inspectionId,
    status = status,
)
