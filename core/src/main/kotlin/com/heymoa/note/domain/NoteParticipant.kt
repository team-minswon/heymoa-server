package com.heymoa.note.domain

import java.time.Instant

/**
 * 그 회의에 누가 있었나. **주인은 계정과 임시 참여자 중 정확히 하나**입니다 (APP-490).
 *
 * `speaker_assignments.participant_id`가 계정이 아니라 이 행을 가리키므로(APP-421), 계정 없는
 * 사람도 화자에 붙을 수 있고 나중에 연동으로 주인만 바뀌어도 **화자 연결은 안 풀립니다.**
 *
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `NoteParticipantEntity` 가 한다(APP-978). [id] 와 감사 시각은 저장 전에는 null 이고
 * 저장소의 `saveAll` 이 돌려준 인스턴스에 채워진다. 변경 감지로 저장되지 않으니 [linkToAccount] 한 쪽이 `saveAll` 을 명시한다.
 */
class NoteParticipant private constructor(
    val id: String?,
    val noteId: String,
    userId: String?,
    guestId: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var userId: String? = userId
        private set

    var guestId: String? = guestId
        private set

    /**
     * 임시 참여자였던 이 기록의 주인을 계정으로 바꾼다 (APP-492).
     *
     * **행을 지우고 새로 만들지 않는 것이 요점이다.** `speaker_assignments.participant_id` 가
     * 이 행의 `id` 를 가리키므로, 새로 발급하면 그 회의의 화자 연결이 CASCADE 로 사라진다.
     * 주인만 바꾸면 `id` 가 그대로라 붙어 있던 화자가 그대로 산다.
     */
    fun linkToAccount(userId: String) {
        require(guestId != null) { "임시 참여자 기록만 계정과 이을 수 있습니다." }
        this.userId = userId
        this.guestId = null
    }

    init {
        require((userId == null) != (guestId == null)) {
            "참여 기록의 주인은 계정과 임시 참여자 중 하나여야 합니다."
        }
    }

    companion object {
        /** 계정이 있는 참여자. */
        fun member(noteId: String, userId: String): NoteParticipant = NoteParticipant(
            id = null,
            noteId = noteId,
            userId = userId,
            guestId = null,
            createdAt = null,
            updatedAt = null,
        )

        /** 계정 없는 참여자. */
        fun guest(noteId: String, guestId: String): NoteParticipant = NoteParticipant(
            id = null,
            noteId = noteId,
            userId = null,
            guestId = guestId,
            createdAt = null,
            updatedAt = null,
        )

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다 — 새 참여 기록은 만들 수 없다. */
        fun restore(
            id: String,
            noteId: String,
            userId: String?,
            guestId: String?,
            createdAt: Instant,
            updatedAt: Instant,
        ): NoteParticipant = NoteParticipant(id, noteId, userId, guestId, createdAt, updatedAt)
    }
}
