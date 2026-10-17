package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.AssignedSpeakerProjection
import com.heymoa.diarization.domain.SpeakerAssignment

interface SpeakerAssignmentRepository {
    fun save(assignment: SpeakerAssignment): SpeakerAssignment

    fun findByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): SpeakerAssignment?

    /**
     * 사라질 참여 기록에 붙어 있던 화자를 살아남을 기록으로 옮긴다.
     *
     * 연동 병합이 같은 회의의 두 참여 기록을 하나로 합치는데, 참여 기록을 지우면 거기 붙은
     * 화자가 `ON DELETE CASCADE` 로 **조용히** 사라진다. 지우기 전에 옮겨야 한다.
     *
     * **V41 이 이걸 가능하게 했다.** 그전에는 살아남는 기록이 화자 둘을 들 수 없어
     * (`uk_speaker_assignments_note_participant`) 이 경우를 아예 건너뛸 수밖에 없었다.
     *
     * @return 옮긴 수. 로그에만 쓴다
     */
    fun repointParticipant(fromParticipantId: String, toParticipantId: String): Long

    /** 화면이 쓰는 모양으로. `participant_id` 를 `userId` 로 풀어서 준다. */
    fun findAssignedByNoteId(noteId: String, labels: Set<String>? = null): List<AssignedSpeakerProjection>
}
