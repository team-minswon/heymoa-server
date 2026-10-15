package com.heymoa.note.domain

import java.time.Instant

/**
 * 회의록 공유 메일의 수신자 한 명입니다. 워크스페이스 밖 주소도 되므로 userId 가 아니라 주소를 가집니다.
 *
 * [status] 가 [NoteShareMailRecipientStatus.PENDING] 이 아니면 이미 처리됐습니다 — 재배달이 와도 다시 보내지 않습니다. [sentAt] 은
 * SES 가 받은 시각이고, [sesMessageId] 는 SES 이벤트를 이 수신자에게 잇는 열쇠입니다.
 *
 * JPA 를 모르는 도메인 모델입니다. 매핑은 영속 모듈의 `NoteShareMailRecipientEntity` 가 하고, [id] 는 저장 전에는 비어 있습니다.
 */
class NoteShareMailRecipient private constructor(
    val id: String?,
    val mailId: String,
    val email: String,
    status: NoteShareMailRecipientStatus,
    sentAt: Instant?,
    sesMessageId: String?,
    statusReason: String?,
    statusChangedAt: Instant?,
) {
    var status: NoteShareMailRecipientStatus = status
        private set

    var sentAt: Instant? = sentAt
        private set

    var sesMessageId: String? = sesMessageId
        private set

    /** 상태를 정한 근거입니다(반송 종류, SES 오류 코드). 화면에 내보내지 않고 운영자가 봅니다. */
    var statusReason: String? = statusReason
        private set

    var statusChangedAt: Instant? = statusChangedAt
        private set

    val isPending: Boolean get() = status == NoteShareMailRecipientStatus.PENDING

    /** SES 가 받았습니다. 이미 이벤트가 먼저 와 상태를 옮겼으면 그대로 두고 빈 값만 채웁니다. */
    fun accept(messageId: String?, at: Instant) {
        record(NoteShareMailRecipientStatus.ACCEPTED, messageId, null, at)
    }

    /** SES 가 접수 단계에서 거절했습니다. 다시 보내도 같은 결과라 큐에 돌려보내지 않습니다. */
    fun reject(reason: String, at: Instant) {
        if (!isPending) return
        status = NoteShareMailRecipientStatus.FAILED
        statusReason = reason
        statusChangedAt = at
    }

    /**
     * SES 이벤트를 반영합니다. 순서가 뒤바뀌거나 같은 이벤트가 또 와도 [NoteShareMailRecipientStatus.canMoveTo] 가 뒤로 가지
     * 않게 막습니다. 바뀌었으면 true 입니다.
     *
     * 접수 응답을 잃었어도(타임아웃) 이벤트가 [sentAt]·[sesMessageId] 를 채웁니다 — 그래야 재배달이 같은 사람에게 또 보내지 않습니다.
     */
    fun record(next: NoteShareMailRecipientStatus, messageId: String?, reason: String?, at: Instant): Boolean {
        require(next != NoteShareMailRecipientStatus.PENDING) { "대기로는 되돌리지 않습니다." }
        if (sentAt == null && next != NoteShareMailRecipientStatus.FAILED) sentAt = at
        if (sesMessageId == null && messageId != null) sesMessageId = messageId
        if (!status.canMoveTo(next)) return false
        status = next
        statusReason = reason
        statusChangedAt = at
        return true
    }

    companion object {
        fun of(mailId: String, email: String) =
            NoteShareMailRecipient(null, mailId, email, NoteShareMailRecipientStatus.PENDING, null, null, null, null)

        /** 저장된 행에서 되살립니다. 영속 모듈의 매핑만 부릅니다. */
        fun restore(
            id: String,
            mailId: String,
            email: String,
            status: NoteShareMailRecipientStatus,
            sentAt: Instant?,
            sesMessageId: String?,
            statusReason: String?,
            statusChangedAt: Instant?,
        ) = NoteShareMailRecipient(id, mailId, email, status, sentAt, sesMessageId, statusReason, statusChangedAt)
    }
}
