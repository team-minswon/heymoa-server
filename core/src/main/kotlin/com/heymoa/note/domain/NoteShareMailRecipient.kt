package com.heymoa.note.domain

import java.time.Instant

/**
 * 회의록 공유 메일의 수신자 한 명입니다. 워크스페이스 밖 주소도 되므로 userId 가 아니라 주소를 가집니다. [status] 가
 * [NoteShareMailRecipientStatus.PENDING] 이 아니면 이미 처리됐습니다 — 재배달이 와도 다시 보내지 않습니다.
 *
 * JPA 를 모르는 도메인 모델입니다. 매핑은 영속 모듈의 `NoteShareMailRecipientEntity` 가 하고, [id] 는 저장 전에는 비어 있습니다.
 */
class NoteShareMailRecipient private constructor(
    val id: String?,
    val mailId: String,
    val email: String,
    status: NoteShareMailRecipientStatus,
    sentAt: Instant?,
) {
    var status: NoteShareMailRecipientStatus = status
        private set

    var sentAt: Instant? = sentAt
        private set

    val isPending: Boolean get() = status == NoteShareMailRecipientStatus.PENDING

    fun markSent(at: Instant) {
        status = NoteShareMailRecipientStatus.SENT
        sentAt = at
    }

    fun markFailed() {
        status = NoteShareMailRecipientStatus.FAILED
    }

    companion object {
        fun of(mailId: String, email: String) =
            NoteShareMailRecipient(null, mailId, email, NoteShareMailRecipientStatus.PENDING, null)

        /** 저장된 행에서 되살립니다. 영속 모듈의 매핑만 부릅니다. */
        fun restore(id: String, mailId: String, email: String, status: NoteShareMailRecipientStatus, sentAt: Instant?) =
            NoteShareMailRecipient(id, mailId, email, status, sentAt)
    }
}
