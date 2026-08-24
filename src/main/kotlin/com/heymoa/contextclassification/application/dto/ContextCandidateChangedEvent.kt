package com.heymoa.contextclassification.application.dto

data class ContextCandidateChangedEvent(
    val eventId: String,
    val noteId: String,
    val runId: String,
    val payload: String,
)
