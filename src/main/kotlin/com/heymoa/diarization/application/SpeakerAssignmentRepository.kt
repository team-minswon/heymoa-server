package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.AssignedSpeakerProjection
import com.heymoa.diarization.domain.SpeakerAssignment

interface SpeakerAssignmentRepository {
    fun save(assignment: SpeakerAssignment): SpeakerAssignment

    fun findByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): SpeakerAssignment?

    /** 한 사람이 두 화자일 수 없다. 새로 붙이기 전에 이전 자리를 찾는다. */
    fun findByNoteIdAndParticipantId(noteId: String, participantId: String): SpeakerAssignment?

    /** 화면이 쓰는 모양으로. `participant_id` 를 `userId` 로 풀어서 준다. */
    fun findAssignedByNoteId(noteId: String): List<AssignedSpeakerProjection>
}
