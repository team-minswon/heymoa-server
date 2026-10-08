package com.heymoa.diarization.domain

/**
 * 사람이 **발화 하나**에만 참석자를 붙인 것.
 *
 * 라벨은 맞는데 그 줄 하나만 남의 말로 붙은 경우다. [SpeakerAssignment] 를 옮기면 나머지
 * 발화가 전부 틀리므로 라벨과 별개의 자리가 필요하다.
 *
 * **읽을 때 이쪽이 [SpeakerAssignment] 를 이긴다.** 더 좁은 범위를 사람이 나중에 골랐다는
 * 뜻이라서다. 대신 그 라벨에 「모든 발화에 적용」을 하면 이 행들이 지워진다 — 그래야
 * 「모든」이 말 그대로가 된다.
 *
 * **[participantId] 가 `NOT NULL` 이다.** [SpeakerAssignment] 의 `null` 은 「참석자 중에
 * 없다」로 사람이 확정한 값인데, 발화 단위에는 그 개념이 없다. 행이 없으면 「라벨을
 * 따른다」, 있으면 「이 사람」 — 두 상태뿐이다. 개별 지정 해제는 이 행을 지우는 것이다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-948). [id] 는 저장 전에는 null 이다. 바꾼 뒤에는 저장소의 `save` 를 명시해야 반영된다.
 */
class SegmentSpeakerAssignment private constructor(
    val id: String?,
    val noteId: String,
    val segmentId: String,
    participantId: String,
    editedByUserId: String,
) {
    /** **계정이 아니라 이 회의의 참여 기록**을 가리킨다 (APP-421 과 같은 규칙). */
    var participantId: String = participantId
        private set

    /** 늦게 온 기계 결과가 사람 정정을 덮지 못하게 하는 근거다. */
    var editedByUserId: String = editedByUserId
        private set

    fun assignTo(participantId: String, editedByUserId: String) {
        this.participantId = participantId
        this.editedByUserId = editedByUserId
    }

    companion object {
        fun create(noteId: String, segmentId: String, participantId: String, editedByUserId: String) =
            SegmentSpeakerAssignment(null, noteId, segmentId, participantId, editedByUserId)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(id: String, noteId: String, segmentId: String, participantId: String, editedByUserId: String) =
            SegmentSpeakerAssignment(id, noteId, segmentId, participantId, editedByUserId)
    }
}
