package com.heymoa.diarization.application

import com.heymoa.diarization.application.exception.SpeakerLabelNotFoundException
import com.heymoa.diarization.domain.LabelAssignment
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.transcription.application.dto.NoteTranscript
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 화자 라벨 **하나**에 참석자를 연결하거나 「참석자 아님」으로 확정한다.
 *
 * 한 번에 여럿을 고치는 경로([AssignNoteSpeakersService])가 생기면서, 라벨 하나의 규칙이
 * 두 벌이 되지 않게 여기로 내렸다. 잠금과 상태 검사는 **부르는 쪽이 한 번만** 한다 —
 * 라벨마다 다시 잠그면 같은 트랜잭션 안에서 의미 없는 왕복만 는다.
 */
@Component
class AssignSpeakerLabelHandler(
    private val speakerTargets: SpeakerTargetHandler,
    private val assignmentRepository: SpeakerAssignmentRepository,
    private val segmentAssignmentRepository: SegmentSpeakerAssignmentRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun assign(
        userId: String,
        noteId: String,
        diarization: NoteTranscript.Diarization,
        label: String,
        assignment: LabelAssignment,
    ) {
        if (diarization.speakers.none { it.label == label }) throw SpeakerLabelNotFoundException()
        val participantId = when (assignment) {
            is LabelAssignment.To -> speakerTargets.participantIdOf(userId, noteId, assignment.target)
            LabelAssignment.NotAnAttendee -> null
        }

        // **「모든 발화에 적용」이 말 그대로가 되게 한다.** 이 라벨에 달린 개별 지정을 지운다.
        // 안 지우면 사람이 「모든」을 골랐는데 몇 줄만 옛 이름으로 남아, 화면이 방금 누른 것과
        // 다르게 보인다. 몇 건이 지워지는지는 web 이 누르기 전에 확인으로 보여준다.
        val clearedOverrides = segmentAssignmentRepository.deleteByNoteIdAndSpeakerLabel(noteId, label)

        val existing = assignmentRepository.findByNoteIdAndSpeakerLabel(noteId, label)
        if (existing != null) {
            existing.assignTo(participantId, userId)
            assignmentRepository.save(existing)
        } else {
            assignmentRepository.save(SpeakerAssignment.create(noteId, label, participantId, userId))
        }

        log.info(
            "화자 연결 완료: noteId={}, label={}, participantId={}, clearedOverrides={}, userId={}",
            noteId,
            label,
            participantId,
            clearedOverrides,
            userId,
        )
    }
}
