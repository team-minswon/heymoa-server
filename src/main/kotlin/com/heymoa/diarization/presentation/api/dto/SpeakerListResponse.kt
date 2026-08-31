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
        /** 붙은 참여 기록. 계정 여부와 상관없이 붙은 사람을 가리키는 값이다 */
        val assignedParticipantId: String?,
        /** 겸용. web이 전환하면 APP-496이 뗀다 — 임시 참여자가 붙으면 `null`이다 */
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
                    it.assignedParticipantId,
                    it.assignedUserId,
                    it.assignedName,
                    it.confirmed,
                )
            },
        )
    }
}
