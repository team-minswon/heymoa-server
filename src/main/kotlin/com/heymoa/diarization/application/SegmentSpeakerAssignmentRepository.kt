package com.heymoa.diarization.application

import com.heymoa.diarization.domain.SegmentSpeakerAssignment

interface SegmentSpeakerAssignmentRepository {
    fun save(assignment: SegmentSpeakerAssignment): SegmentSpeakerAssignment

    fun findBySegmentId(segmentId: String): SegmentSpeakerAssignment?

    fun delete(assignment: SegmentSpeakerAssignment)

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

    /**
     * 한 화자 라벨에 달린 개별 지정을 전부 지운다.
     *
     * 「이 화자의 모든 발화에 적용」이 부르는 자리다. 안 지우면 사람이 「모든」을 골랐는데
     * 몇 줄만 옛 이름으로 남아, 화면이 방금 누른 것과 다르게 보인다.
     *
     * @return 지운 수. 로그에만 쓴다
     */
    fun deleteByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): Long
}
