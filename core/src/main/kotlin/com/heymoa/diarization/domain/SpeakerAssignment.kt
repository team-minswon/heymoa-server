package com.heymoa.diarization.domain

/**
 * 사람이 화자에 참석자를 붙인 것 (APP-421).
 *
 * **행이 있다는 것 자체가 「사람이 답했다」이다.** 미결정은 이 행이 없는 것으로 표현되고,
 * `participantId == null` 은 「모르겠다」가 아니라 **「참석자 중에 없다」로 확정한 것**이다.
 *
 * 되돌릴 값을 따로 두면 「아직 안 봤다」와 「봤는데 모르는 사람이다」가 같은 값이 되어
 * **남은 화자를 셀 수 없게 된다** — 그러면 배너가 입을 다물 방법이 없다.
 *
 * **한 사람이 여러 화자를 맡을 수 있다.** V41 이 `(note_id, participant_id)` 유니크를 뗐다 —
 * pyannote 가 한 사람을 둘로 쪼갠 회의에서 그것이 유일한 정정이라서다. 그래서 참여 기록으로
 * 이 표를 찾을 때는 **여러 행이 나올 수 있다.**
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-948). [id] 는 저장 전에는 null 이다. 바꾼 뒤에는 저장소의 `save` 를 명시해야 반영된다.
 */
class SpeakerAssignment private constructor(
    val id: String?,
    val noteId: String,
    val speakerLabel: String,
    participantId: String?,
    editedByUserId: String,
) {
    /** **계정이 아니라 이 회의의 참여 기록**을 가리킨다. `null` 은 「참석자 중에 없다」. */
    var participantId: String? = participantId
        private set

    /** 늦게 온 기계 결과가 사람 정정을 덮지 못하게 하는 근거다. */
    var editedByUserId: String = editedByUserId
        private set

    fun assignTo(participantId: String?, editedByUserId: String) {
        this.participantId = participantId
        this.editedByUserId = editedByUserId
    }

    companion object {
        fun create(noteId: String, speakerLabel: String, participantId: String?, editedByUserId: String) =
            SpeakerAssignment(null, noteId, speakerLabel, participantId, editedByUserId)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(id: String, noteId: String, speakerLabel: String, participantId: String?, editedByUserId: String) =
            SpeakerAssignment(id, noteId, speakerLabel, participantId, editedByUserId)
    }
}
