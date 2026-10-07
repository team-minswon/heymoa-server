package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReceiptPayload

/** callback 원문을 영수증으로 읽는다. 구현은 infra/ai 의 `MeetingAnalysisResponseReader` 다. */
interface MeetingAnalysisResponseReadPort {
    /** 받은 원문을 검사해 읽는다. */
    fun received(analysisRequestId: String, body: String): MeetingAnalysisReceiptPayload

    /** 수신이 검사해 저장한 원문을 다시 검사하지 않고 읽는다. */
    fun stored(callbackBody: String): MeetingAnalysisReceiptPayload
}
