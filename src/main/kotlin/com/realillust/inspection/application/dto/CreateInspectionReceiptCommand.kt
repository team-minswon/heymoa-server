package com.realillust.inspection.application.dto

import tools.jackson.databind.JsonNode

data class CreateInspectionReceiptCommand(
    val organizationId: Long,
    val apiKeyId: Long,
    val requestPayload: JsonNode,
)
