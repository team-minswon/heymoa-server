package com.realillust.analysis.application.dto

import com.fasterxml.jackson.databind.JsonNode

data class ImageAnalysisWorkerRequest(val analysisId: String, val organizationId: Long, val requestPayload: JsonNode)
