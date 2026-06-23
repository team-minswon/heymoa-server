package com.realillust.inspection.infra.client

sealed class ImageAnalysisWorkerClientException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

class RetryableImageAnalysisWorkerClientException(
    message: String,
    cause: Throwable? = null,
) : ImageAnalysisWorkerClientException(message, cause)

class NonRetryableImageAnalysisWorkerClientException(
    message: String,
    cause: Throwable? = null,
) : ImageAnalysisWorkerClientException(message, cause)
