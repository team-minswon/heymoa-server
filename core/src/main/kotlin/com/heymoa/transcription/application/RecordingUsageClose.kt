package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.transcription.domain.TranscriptionSession

/**
 * 세션이 닫히는 자리(완료·중단·만료)에서 부른다(APP-1562). 봉인됐으면 그 값으로 정산하고, 아니면 남은 예약만 푼다 — 스트림이 늦게 봉인하면
 * 그 봉인 경로의 정산이 실제 길이를 센다. 리스 만료만으로는 부르지 않는다(닫힌 것을 확인한 뒤에만).
 */
fun RecordingUsagePort.onSessionClosed(session: TranscriptionSession, projectId: String) {
    val sessionId = requireNotNull(session.id) { "저장된 세션 ID가 없습니다." }
    session.audioSamples?.let { settle(sessionId, projectId, it, closed = true) } ?: release(sessionId)
}
