package com.heymoa.note.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 결과 메일의 수신자 한 명. [sentAt] 이 있으면 이미 나갔다 — 재배달이 와도 다시 보내지 않는다. */
@Entity
@Table(name = "note_result_mail_recipients")
class NoteResultMailRecipient private constructor(
    @Column(length = 13, nullable = false, updatable = false) val mailId: String,
    @Column(length = 13, nullable = false, updatable = false) val userId: String,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column
    var sentAt: Instant? = null
        protected set

    fun markSent(at: Instant) {
        sentAt = at
    }

    companion object {
        fun of(mailId: String, userId: String) = NoteResultMailRecipient(mailId, userId)
    }
}
