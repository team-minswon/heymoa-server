package com.heymoa.shared.application

import java.time.Instant

/**
 * 회의 분석 요청의 상태 전이 기록 포트. 구현(`MeetingAnalysisLifecycleLog`)은 로거를 선언한 클래스라
 * 로거 이름이 운영 대시보드에 읽히므로 패키지를 옮기지 않고, 호출하는 쪽은 이 포트만 안다.
 */
interface MeetingAnalysisLifecycle {
    fun captured(requestId: String, noteId: String)

    fun completed(requestId: String, noteId: String, runId: String, succeeded: Int, failed: Int, requestedAt: Instant)

    fun progressed(requestId: String, noteId: String, runId: String, succeeded: Int, failed: Int)

    fun rejected(requestId: String, noteId: String, requestedAt: Instant)

    fun lateCallback(requestId: String, noteId: String, sweptAsExpired: Boolean, requestedAt: Instant)

    fun expired(count: Int)
}
