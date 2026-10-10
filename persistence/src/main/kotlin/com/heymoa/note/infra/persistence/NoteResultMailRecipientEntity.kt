package com.heymoa.note.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.note.domain.NoteResultMailRecipient
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 결과 메일 수신자 한 명의 JPA 매핑입니다. 바뀌는 값은 `sentAt` 하나입니다. 도메인 모델은 [NoteResultMailRecipient] 입니다. */
@Entity
@Table(name = "note_result_mail_recipients")
class NoteResultMailRecipientEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val mailId: String,
    @Column(length = 13, nullable = false, updatable = false) val userId: String,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column
    var sentAt: Instant? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. */
    fun reflect(recipient: NoteResultMailRecipient) {
        sentAt = recipient.sentAt
    }

    fun toDomain(): NoteResultMailRecipient = NoteResultMailRecipient.restore(
        id = requireNotNull(id) { "저장되지 않은 수신자 엔티티는 도메인 모델로 옮길 수 없습니다" },
        mailId = mailId,
        userId = userId,
        sentAt = sentAt,
    )

    companion object {
        fun from(recipient: NoteResultMailRecipient): NoteResultMailRecipientEntity =
            NoteResultMailRecipientEntity(recipient.mailId, recipient.userId).also { it.reflect(recipient) }
    }
}
