package com.heymoa.agentcontext.application.dto

data class AgentTranscriptPage(
    val segments: List<InternalTranscriptSegmentProjection>,
    val throughSequence: Long,
    val nextAfterSequence: Long?,
    val hasMore: Boolean,
    val meetingEnded: Boolean,
    val speakers: Map<String, AgentSpeaker> = emptyMap(),
)
