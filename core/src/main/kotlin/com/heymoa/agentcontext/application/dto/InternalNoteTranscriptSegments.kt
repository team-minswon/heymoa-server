package com.heymoa.agentcontext.application.dto

data class InternalNoteTranscriptSegments(
    val segments: List<InternalTranscriptSegmentProjection>,
    val meetingEnded: Boolean,
    /**
     * [meetingEnded] 면 항상 non-null이고 `null`은 「아직 안 끝났다」다. 발화가 없는 회의는 `0`.
     *
     * discovery 에만 두면 최근 종료 창의 길이가 정합성 경로로 들어와서, 여기에도 싣는다 (APP-451).
     */
    val boundarySequence: Long?,
)
