package com.heymoa.diarization.application

import com.heymoa.diarization.application.exception.SpeakerLabelNotFoundException
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteParticipantJoinHandler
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
    private val participantJoinHandler: NoteParticipantJoinHandler,
    private val assignmentRepository: SpeakerAssignmentRepository,
    private val segmentAssignmentRepository: SegmentSpeakerAssignmentRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 대상을 가리키는 열쇠가 셋이고 **뜻이 다르다.**
     *
     * - [targetParticipantId] — 이 회의의 참여 기록. 계정 없는 임시 참여자와 워크스페이스를
     *   떠난 사람은 이것으로만 가리킬 수 있다
     * - [targetUserId] — 계정. **이 회의의 참여자가 아니면 참여자로 넣고 지정한다**
     * - [targetGuestId] — 워크스페이스의 임시 참여자. 위와 같다
     *
     * **셋 다 `null` 이면 「참석자 중에 없다」로 확정**한 것이다.
     */
    fun assign(
        userId: String,
        noteId: String,
        diarization: NoteTranscript.Diarization,
        label: String,
        targetParticipantId: String? = null,
        targetUserId: String? = null,
        targetGuestId: String? = null,
    ) {
        // 검증 계층(AssignSpeakerRequest)이 이미 막지만 여기도 남긴다 — 코드에서 잘못 부르는
        // 것을 막는 다른 경계다. 서로 다른 사람을 가리키면 고를 근거가 없다.
        require(listOfNotNull(targetParticipantId, targetUserId, targetGuestId).size <= 1) {
            "화자 지정 대상은 참여 기록·계정·임시 참여자 중 하나로만 지정할 수 있습니다."
        }
        if (diarization.speakers.none { it.label == label }) throw SpeakerLabelNotFoundException()

        // 어느 열쇠로 받았든 **이 회의의 참여 기록**으로 좁혀서 저장한다. 참여 기록 id 는
        // 식별자만 있으면 보낼 수 있는 값이라, 이 회의 것인지 확인하는 것이 신뢰 경계다.
        val participantId = when {
            targetParticipantId != null ->
                // **임시 참여자 것이면 그 행도 잠근다.** 삭제가 그 사람을 지우면 이
                // 참여 기록이 CASCADE 로 사라져, 아래 지정이 FK 위반으로 죽는다.
                participantJoinHandler.resolveExisting(userId, noteId, targetParticipantId)

            // **참여자가 아니면 참여자로 넣는다.** 후보가 워크스페이스 멤버 전원이라 여기
            // 처음 오는 사람이 흔하다. 화면이 참여자 등록을 따로 부르지 않는 이유는
            // `NoteParticipantJoinHandler` 에 적었다.
            targetUserId != null ->
                participantJoinHandler.resolveOrJoin(userId, noteId, targetUserId)

            // 계정 없는 사람의 짝. 이 회의에 아직 없는 워크스페이스 임시 참여자를 고르면
            // 여기로 온다 — 안 열어 두면 화면이 **같은 이름을 하나 더 만든다.**
            targetGuestId != null ->
                participantJoinHandler.resolveOrJoinGuest(userId, noteId, targetGuestId)

            // 셋 다 없으면 「참석자 중에 없다」로 확정한 것이다. 미결정과 다르다.
            else -> null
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
