package com.heymoa.diarization.application

import com.heymoa.diarization.application.exception.DiarizationNotMappedException
import com.heymoa.diarization.application.exception.ParticipantNotInNoteException
import com.heymoa.diarization.application.exception.SpeakerLabelNotFoundException
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantJoinHandler
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.transcription.application.dto.NoteTranscript
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 화자에 참석자를 연결하거나 「참석자 아님」으로 확정한다 (APP-421 · APP-491).
 *
 * **이것이 「이 화자의 모든 발화에 적용」이다.** 발화 하나만 고치는 쪽은
 * [AssignSegmentSpeakerService] 다.
 *
 * **한 사람이 여러 화자를 맡을 수 있다.** pyannote 가 한 사람을 둘로 쪼개는 일이 실제로
 * 있고, 그때 사람이 할 수 있는 유일한 정정이 「이 둘은 같은 사람」이다. 예전에는 새로
 * 붙이면 앞 화자에서 조용히 떨어져 고칠수록 나빠졌다.
 *
 * **응답이 화자 목록 전체다.** 이제 딸려 바뀌는 화자는 없지만, 화면이 이 응답 하나로
 * 목록을 갈아 끼우고 있어 모양을 유지한다.
 */
@Service
class AssignNoteSpeakerService(
    private val noteAccessHandler: NoteAccessHandler,
    private val participantRepository: NoteParticipantRepository,
    private val participantJoinHandler: NoteParticipantJoinHandler,
    private val assignmentRepository: SpeakerAssignmentRepository,
    private val segmentAssignmentRepository: SegmentSpeakerAssignmentRepository,
    private val diarizationView: DiarizationViewHandler,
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
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        label: String,
        targetParticipantId: String? = null,
        targetUserId: String? = null,
        targetGuestId: String? = null,
    ): NoteTranscript.Diarization {
        // 검증 계층(AssignSpeakerRequest)이 이미 막지만 여기도 남긴다 — 코드에서 잘못 부르는
        // 것을 막는 다른 경계다. 서로 다른 사람을 가리키면 고를 근거가 없다.
        require(listOfNotNull(targetParticipantId, targetUserId, targetGuestId).size <= 1) {
            "화자 지정 대상은 참여 기록·계정·임시 참여자 중 하나로만 지정할 수 있습니다."
        }
        // **노트에 닿는 워크스페이스 멤버면 누구나 고친다.** 참석 여부로 묶지 않는다 —
        // 회의록을 정리하는 사람이 그 회의에 안 들어간 경우가 흔하고, 묶으면 그 사람이
        // 아무것도 못 고친다. 누가 고쳤는지는 `edited_by_user_id` 가 남긴다.
        //
        // **잠그면서 읽는다.** 아래에서 이 라벨의 발화 단위 지정을 먼저 지우고 그다음
        // `speaker_assignments` 를 쓰는데, 그 INSERT 의 FK 검사가 노트에 `FOR KEY SHARE` 를
        // 잡는다. 노트를 안 잠그면 **자식을 지운 뒤 부모를 기다리는** 순서가 되어, 노트를
        // 먼저 잠그고 참여자를 CASCADE 로 지우는 참여자 전체 교체와 정확히 반대로 물린다.
        // `AssignSegmentSpeakerService` 가 같은 이유로 같은 자리에서 잠근다 — 한쪽만
        // 고치면 재현이 안 되는 500 이 다른 경로로 남는다.
        noteAccessHandler.requireNoteProjectForUpdate(userId, noteId)

        val diarization = diarizationView.of(noteId)
        if (diarization.status != NoteTranscript.Diarization.Status.MAPPED) {
            throw DiarizationNotMappedException()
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
        } else {
            assignmentRepository.save(SpeakerAssignment.create(noteId, label, participantId, userId))
        }

        log.info(
            "화자를 연결했습니다: noteId={}, label={}, participantId={}, clearedOverrides={}, editedBy={}",
            noteId,
            label,
            participantId,
            clearedOverrides,
            userId,
        )
        return diarizationView.of(noteId)
    }
}
