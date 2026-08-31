package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.SegmentSpeaker
import com.heymoa.diarization.application.exception.ParticipantNotInNoteException
import com.heymoa.diarization.application.exception.SegmentNotDiarizedException
import com.heymoa.diarization.application.exception.TranscriptSegmentNotFoundException
import com.heymoa.diarization.domain.SegmentSpeakerAssignment
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantJoinHandler
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * **발화 하나에만** 참석자를 붙이거나, 붙였던 것을 뗀다.
 *
 * 라벨은 맞는데 그 줄 하나만 남의 말로 붙은 경우다. `AssignNoteSpeakerService` 로 라벨을
 * 통째로 옮기면 나머지 발화가 전부 틀린다.
 *
 * **[targetParticipantId] 가 `null` 이면 개별 지정 해제다.** 「참석자 중에 없다」가 아니다 —
 * 그 값은 라벨 단위에만 있고, 여기서 `null` 은 「이 발화는 다시 라벨을 따른다」는 뜻이다.
 * 그래서 행을 비우는 게 아니라 지운다.
 */
@Service
class AssignSegmentSpeakerService(
    private val noteAccessHandler: NoteAccessHandler,
    private val participantRepository: NoteParticipantRepository,
    private val participantJoinHandler: NoteParticipantJoinHandler,
    private val segmentRepository: TranscriptSegmentRepository,
    private val assignmentRepository: SegmentSpeakerAssignmentRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        segmentId: String,
        targetParticipantId: String? = null,
        targetUserId: String? = null,
        targetGuestId: String? = null,
    ): SegmentSpeaker {
        // 검증 계층(AssignSegmentSpeakerRequest)이 이미 막지만 여기도 남긴다 — 코드에서 잘못
        // 부르는 것을 막는 다른 경계다.
        require(listOfNotNull(targetParticipantId, targetUserId, targetGuestId).size <= 1) {
            "화자 지정 대상은 참여 기록·계정·임시 참여자 중 하나로만 지정할 수 있습니다."
        }
        // 라벨 지정과 같은 문지기다 — **노트에 닿는 워크스페이스 멤버면 누구나** 고친다.
        //
        // **노트를 먼저 잠근다. 조건 없이.**
        //
        // `DeleteNoteService` 는 노트를 잠근 뒤 CASCADE 로 발화를 기다린다. 이쪽이 발화를
        // 먼저 잠그면 `발화 → 노트` 와 `노트 → 발화` 가 맞물려 순환 대기가 된다.
        //
        // **대상을 어떻게 가리켰든 노트 락이 필요하다.** 참여자를 넣는 경로만 그런 것이
        // 아니다 — `segment_speaker_assignments` 는 `note_id` FK 를 갖고, INSERT 의 FK 검사가
        // 부모 행에 `FOR KEY SHARE` 를 잡는다. 그때는 삭제가 이미 노트를 배타로 들고 발화를
        // 기다리는 중이라 똑같이 물린다. 조건을 달면 **드문 쪽만 고치고 흔한 쪽을 남기는 셈**이다.
        //
        // 대가는 같은 회의의 서로 다른 발화를 동시에 고치는 것이 직렬화되는 것이다. 사람 손
        // 속도라 문제가 안 되고, 반대쪽 대가는 재현이 안 되는 500 이다.
        noteAccessHandler.requireNoteProjectForUpdate(userId, noteId)

        // 발화 id 는 식별자만 있으면 보낼 수 있는 값이라, 이 회의 것인지 확인하는 것이
        // 신뢰 경계다
        // **잠그고 읽는다.** 아래가 「지정이 있나 보고 없으면 만든다」라, 같은 발화에 동시에
        // 온 두 요청이 둘 다 없다고 읽으면 둘 다 INSERT 하고 유니크가 뒤에서 500 을 낸다.
        // 더블 클릭이나 재시도만으로도 멱등해야 할 PUT 이 실패하던 자리다.
        val segment = segmentRepository.findByNoteIdAndIdForUpdate(noteId, segmentId)
            ?: throw TranscriptSegmentNotFoundException()

        // **화자 라벨이 없는 발화는 안 받는다.** 화면은 라벨이 붙은 줄에만 이 메뉴를 띄우므로,
        // 라벨 없는 줄에 지정을 저장하면 **화면에서 다시 지울 방법이 없는 행**이 남는다.
        if (segment.speakerLabel == null) throw SegmentNotDiarizedException()

        val existing = assignmentRepository.findBySegmentId(segmentId)

        if (targetParticipantId == null && targetUserId == null && targetGuestId == null) {
            existing?.let(assignmentRepository::delete)
            log.info(
                "발화의 개별 화자 지정을 해제했습니다: noteId={}, segmentId={}, had={}, editedBy={}",
                noteId,
                segmentId,
                existing != null,
                userId,
            )
            return SegmentSpeaker(segmentId, null)
        }

        // 라벨 지정과 같은 규칙이다 — 참여 기록으로 가리키면 이 회의 것인지 보고, 계정으로
        // 가리키면 **참여자가 아닐 때 참여자로 넣는다.**
        val participantId = when {
            targetParticipantId != null ->
                // **임시 참여자 것이면 그 행도 잠근다.** 삭제가 그 사람을 지우면 이
                // 참여 기록이 CASCADE 로 사라져, 아래 지정이 FK 위반으로 죽는다.
                participantJoinHandler.resolveExisting(userId, noteId, targetParticipantId)

            targetUserId != null -> participantJoinHandler.resolveOrJoin(userId, noteId, targetUserId)

            else -> participantJoinHandler.resolveOrJoinGuest(userId, noteId, requireNotNull(targetGuestId))
        }

        if (existing != null) {
            existing.assignTo(participantId, userId)
        } else {
            assignmentRepository.save(
                SegmentSpeakerAssignment.create(noteId, segmentId, participantId, userId),
            )
        }

        log.info(
            "발화에 화자를 연결했습니다: noteId={}, segmentId={}, participantId={}, editedBy={}",
            noteId,
            segmentId,
            participantId,
            userId,
        )
        return SegmentSpeaker(segmentId, participantId)
    }
}
