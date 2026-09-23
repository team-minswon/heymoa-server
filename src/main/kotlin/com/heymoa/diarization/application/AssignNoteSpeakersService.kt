package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.SpeakerAssignmentCommand
import com.heymoa.diarization.application.exception.DiarizationNotMappedException
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.NoteTranscript
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 화자 여럿을 한 번에 연결한다.
 *
 * 화면이 화자를 한 명씩 지정하면 요청이 화자 수만큼 나가고, **그 사이에 실패하면 절반만
 * 붙은 상태**가 남는다. 한 트랜잭션으로 묶으면 전부 붙거나 아무것도 안 붙는다.
 *
 * **본문에 실린 라벨만 바꾸는 멱등 벌크다.** 엄밀한 전체 교체로 만들지 않았다 — 그러면
 * 본문에 없는 라벨의 확정(「참석자 중에 없다」)을 지우는 길이 처음 열리는데, 그것을 되돌릴
 * API 가 없고 화면이 그 사실에 의존한다. 같은 본문을 두 번 보내면 결과가 같다.
 */
@Service
class AssignNoteSpeakersService(
    private val noteAccessHandler: NoteAccessHandler,
    private val assignSpeakerLabel: AssignSpeakerLabelHandler,
    private val diarizationView: DiarizationViewHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        assignments: List<SpeakerAssignmentCommand>,
    ): NoteTranscript.Diarization {
        // 잠금과 상태 검사는 라벨 수와 무관하게 **한 번만** 한다. 잠그는 이유는
        // [AssignNoteSpeakerService] 에 적혀 있다 — 자식을 지운 뒤 부모를 기다리는 순서가
        // 참여자 전체 교체와 정확히 반대로 물린다.
        noteAccessHandler.requireNoteProjectForUpdate(userId, noteId)

        val diarization = diarizationView.of(noteId)
        if (diarization.status != NoteTranscript.Diarization.Status.MAPPED) {
            throw DiarizationNotMappedException()
        }
        assignments.forEach {
            assignSpeakerLabel.assign(
                userId = userId,
                noteId = noteId,
                diarization = diarization,
                label = it.label,
                targetParticipantId = it.participantId,
                targetUserId = it.userId,
                targetGuestId = it.guestId,
            )
        }
        log.info("화자를 한 번에 연결했습니다: noteId={}, count={}, editedBy={}", noteId, assignments.size, userId)
        return diarizationView.of(noteId)
    }
}
