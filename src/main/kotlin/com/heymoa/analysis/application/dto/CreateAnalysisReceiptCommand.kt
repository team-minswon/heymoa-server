package com.heymoa.analysis.application.dto

import com.fasterxml.jackson.databind.JsonNode

data class CreateAnalysisReceiptCommand(val organizationId: Long, val apiKeyId: Long, val requestPayload: JsonNode)
