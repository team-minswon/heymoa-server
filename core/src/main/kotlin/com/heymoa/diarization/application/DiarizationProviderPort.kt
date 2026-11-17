package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizeApiRequest
import com.heymoa.diarization.application.dto.DiarizeApiResponse

/** 화자 분리 업체(pyannote)의 제출·조회 API. 구현은 infra/pyannote 의 `PyannoteApi`(HTTP 인터페이스 프록시)다. */
interface DiarizationProviderPort {
    fun diarize(request: DiarizeApiRequest): DiarizeApiResponse

    /** 원문을 그대로 돌려준다. */
    fun fetchJobRaw(jobId: String): String
}
