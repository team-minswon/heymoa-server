package com.realillust.analysis.application.dto

import tools.jackson.databind.JsonNode

data class CreateAnalysisReceiptCommand(
    val organizationId: Long,
    val apiKeyId: Long,
    val requestPayload: JsonNode,
)
