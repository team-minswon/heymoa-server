package com.realillust.analysis.application.dto

import org.springframework.core.io.Resource

data class ImageAnalysisWorkerRequest(val image: Resource, val temporaryField: String)
