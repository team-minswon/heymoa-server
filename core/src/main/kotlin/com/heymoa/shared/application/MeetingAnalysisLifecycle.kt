package com.heymoa.shared.application

import java.time.Instant

interface MeetingAnalysisLifecycle {
    fun captured(requestId: String, noteId: String)

    fun completed(requestId: String, noteId: String, runId: String, succeeded: Int, failed: Int, requestedAt: Instant)

    fun progressed(requestId: String, noteId: String, runId: String, succeeded: Int, failed: Int)

    fun rejected(requestId: String, noteId: String, requestedAt: Instant)

    fun lateCallback(requestId: String, noteId: String, sweptAsExpired: Boolean, requestedAt: Instant)

    fun expired(count: Int)
}
