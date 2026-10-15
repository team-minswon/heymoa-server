package com.heymoa.note.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailRecipient
import com.heymoa.note.domain.NoteShareMailRecipientStatus
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/**
 * 공유 메일 수신자 한 명의 JPA 매핑입니다. 바뀌는 값은 발송 상태와 그 근거(`status`·`sentAt`·`sesMessageId`·`statusReason`·
 * `statusChangedAt`)입니다. 도메인 모델은 [NoteShareMailRecipient] 입니다.
 */
@Entity
@Table(name = "note_share_mail_recipients")
class NoteShareMailRecipientEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val mailId: String,
    @Column(length = NoteShareMail.MAX_EMAIL_LENGTH, nullable = false, updatable = false) val email: String,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: NoteShareMailRecipientStatus = NoteShareMailRecipientStatus.PENDING
        protected set

    @Column
    var sentAt: Instant? = null
        protected set

    @Column(length = 100)
    var sesMessageId: String? = null
        protected set

    @Column(length = 100)
    var statusReason: String? = null
        protected set

    @Column
    var statusChangedAt: Instant? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. */
    fun reflect(recipient: NoteShareMailRecipient) {
        status = recipient.status
        sentAt = recipient.sentAt
        sesMessageId = recipient.sesMessageId
        statusReason = recipient.statusReason?.take(STATUS_REASON_LENGTH)
        statusChangedAt = recipient.statusChangedAt
    }

    fun toDomain(): NoteShareMailRecipient = NoteShareMailRecipient.restore(
        id = requireNotNull(id) { "저장되지 않은 수신자 엔티티는 도메인 모델로 옮길 수 없습니다" },
        mailId = mailId,
        email = email,
        status = status,
        sentAt = sentAt,
        sesMessageId = sesMessageId,
        statusReason = statusReason,
        statusChangedAt = statusChangedAt,
    )

    companion object {
        private const val STATUS_REASON_LENGTH = 100

        fun from(recipient: NoteShareMailRecipient): NoteShareMailRecipientEntity =
            NoteShareMailRecipientEntity(recipient.mailId, recipient.email).also { it.reflect(recipient) }
    }
}
