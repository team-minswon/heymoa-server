package com.heymoa.note.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.note.domain.NoteAgenda
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 사전 안건의 JPA 매핑이다. 규칙은 도메인 모델 [NoteAgenda] 가 갖고, 여기는 열과 id 부여만 안다. */
@Entity
@Table(name = "note_agendas")
class NoteAgendaEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val createdBy: String,
) : AuditableJpaEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(length = NoteAgenda.MAX_CONTENT_LENGTH, nullable = false)
    var content: String = ""
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. `updatable = false` 인 열은 처음 저장할 때만 쓰인다. */
    fun reflect(agenda: NoteAgenda) {
        content = agenda.content
    }

    fun toDomain(): NoteAgenda = NoteAgenda.restore(
        id = requireNotNull(id) { "저장되지 않은 안건 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        createdBy = createdBy,
        content = content,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(agenda: NoteAgenda): NoteAgendaEntity =
            NoteAgendaEntity(agenda.noteId, agenda.createdBy).also { it.reflect(agenda) }
    }
}
