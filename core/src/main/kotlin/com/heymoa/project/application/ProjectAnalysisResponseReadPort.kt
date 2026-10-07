package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectAnalysisReceiptPayload

/** AI callback 을 영수증으로 읽고 검사한다. 구현은 infra/ai 의 `ProjectAnalysisResponseReader` 다. */
interface ProjectAnalysisResponseReadPort {
    fun payload(analysisRequestId: String, body: String): ProjectAnalysisReceiptPayload
}
