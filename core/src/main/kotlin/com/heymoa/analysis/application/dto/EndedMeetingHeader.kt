package com.heymoa.analysis.application.dto

import java.time.Instant

data class EndedMeetingHeader(val noteId: String, val title: String, val startedAt: Instant)

data class RelationsCallbackSelection(val requestId: String, val createdAt: Instant, val body: String)
