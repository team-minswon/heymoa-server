package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizeApiRequest
import com.heymoa.diarization.application.dto.DiarizeApiResponse

interface DiarizationProviderPort {
    fun diarize(request: DiarizeApiRequest): DiarizeApiResponse

    fun fetchJobRaw(jobId: String): String
}
