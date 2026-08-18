package com.heymoa.diarization.presentation.api.dto

import com.heymoa.transcription.application.dto.NoteTranscript

/**
 * 화자 목록 (APP-421). `GET /transcript` 의 `diarization.speakers[]` 와 **같은 모양**이다 —
 * 화면이 응답을 그대로 캐시에 갈아 끼우기 때문에 다르면 안 맞는다.
 */
data class SpeakerListResponse(val speakers: List<Speaker>) {
    data class Speaker(
        val label: String,
        val speakingMs: Long,
        val segmentCount: Int,
        val representativeSegmentId: String,
        val assignedUserId: String?,
        val assignedName: String?,
        val confirmed: Boolean,
    )

    companion object {
        fun from(diarization: NoteTranscript.Diarization) = SpeakerListResponse(
            diarization.speakers.map {
                Speaker(
                    it.label,
                    it.speakingMs,
                    it.segmentCount,
                    it.representativeSegmentId,
                    it.assignedUserId,
                    it.assignedName,
                    it.confirmed,
                )
            },
        )
    }
}
