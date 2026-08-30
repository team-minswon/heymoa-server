package com.heymoa.note.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 그 회의에 누가 있었나. **주인은 계정과 임시 참여자 중 정확히 하나**입니다 (APP-490).
 *
 * `speaker_assignments.participant_id`가 계정이 아니라 이 행을 가리키므로(APP-421), 계정 없는
 * 사람도 화자에 붙을 수 있고 나중에 연동으로 주인만 바뀌어도 **화자 연결은 안 풀립니다.**
 */
@Entity
@Table(name = "note_participants")
class NoteParticipant private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
    userId: String?,
    guestId: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 13)
    var userId: String? = userId
        protected set

    @Column(length = 13)
    var guestId: String? = guestId
        protected set

    /**
     * 임시 참여자였던 이 기록의 주인을 계정으로 바꾼다 (APP-492).
     *
     * **행을 지우고 새로 만들지 않는 것이 요점이다.** `speaker_assignments.participant_id` 가
     * 이 행의 `id` 를 가리키므로, 새로 발급하면 그 회의의 화자 연결이 CASCADE 로 사라진다.
     * 주인만 바꾸면 `id` 가 그대로라 붙어 있던 화자가 그대로 산다.
     */
    fun linkToAccount(userId: String) {
        require(guestId != null) { "임시 참여자 기록만 계정과 이을 수 있습니다." }
        require(userId.length == 13) { "유저 ID는 13자리여야 합니다." }
        this.userId = userId
        this.guestId = null
    }

    init {
        // allOpen이 @Entity 프로퍼티를 open으로 바꾸므로 프로퍼티는 스마트 캐스트가 안 됩니다.
        // 지역 변수로 받아 검증합니다.
        val owningUserId = userId
        val owningGuestId = guestId

        require(noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
        require((owningUserId == null) != (owningGuestId == null)) {
            "참여 기록의 주인은 계정과 임시 참여자 중 하나여야 합니다."
        }
        require(owningUserId == null || owningUserId.length == 13) { "유저 ID는 13자리여야 합니다." }
        require(owningGuestId == null || owningGuestId.length == 13) { "임시 참여자 ID는 13자리여야 합니다." }
    }

    companion object {
        /** 계정이 있는 참여자. */
        fun member(noteId: String, userId: String): NoteParticipant =
            NoteParticipant(noteId = noteId, userId = userId, guestId = null)

        /** 계정 없는 참여자. */
        fun guest(noteId: String, guestId: String): NoteParticipant =
            NoteParticipant(noteId = noteId, userId = null, guestId = guestId)
    }
}
