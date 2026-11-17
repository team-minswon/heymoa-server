package com.heymoa.agentcontext.application.dto

data class InternalNoteTranscriptSegments(
    val segments: List<InternalTranscriptSegmentProjection>,
    val meetingEnded: Boolean,
    /** [meetingEnded] 면 항상 non-null 이고 null 은 아직 안 끝났다는 뜻입니다. 발화가 없는 회의는 `0` 입니다. */
    val boundarySequence: Long?,
)
