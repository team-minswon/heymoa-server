package com.heymoa.diarization.application

import com.heymoa.diarization.application.exception.DiarizationNotMappedException
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.NoteTranscript
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 화자에 참석자를 연결하거나 「참석자 아님」으로 확정한다 (APP-421 · APP-491).
 *
 * **이것이 「이 화자의 모든 발화에 적용」이다.** 발화 하나만 고치는 쪽은
 * [AssignSegmentSpeakerService], 한 번에 여럿을 고치는 쪽은 [AssignNoteSpeakersService] 다.
 * 라벨 하나의 규칙은 [AssignSpeakerLabelHandler] 한 곳에 있다.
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
    private val assignSpeakerLabel: AssignSpeakerLabelHandler,
    private val diarizationView: DiarizationViewHandler,
) {
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        label: String,
        targetParticipantId: String? = null,
        targetUserId: String? = null,
        targetGuestId: String? = null,
    ): NoteTranscript.Diarization {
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
        assignSpeakerLabel.assign(
            userId = userId,
            noteId = noteId,
            diarization = diarization,
            label = label,
            targetParticipantId = targetParticipantId,
            targetUserId = targetUserId,
            targetGuestId = targetGuestId,
        )
        return diarizationView.of(noteId)
    }
}
