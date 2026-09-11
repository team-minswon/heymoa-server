package com.heymoa.note.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 회의 전·중에 사람이 만드는 사전 안건. 회의 분석 요청의 입력으로만 쓰이고 검토본·프로젝트 지식에 들어가지 않는다. */
@Entity
@Table(name = "note_agendas")
class NoteAgenda private constructor(
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    @Column(length = 13, nullable = false, updatable = false) val createdBy: String,
    content: String,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(length = MAX_CONTENT_LENGTH, nullable = false)
    var content: String = content
        protected set

    init {
        require(content.isNotBlank()) { "안건 내용은 비울 수 없습니다." }
    }

    fun edit(next: String) {
        require(next.isNotBlank()) { "안건 내용은 비울 수 없습니다." }
        content = next
    }

    companion object {
        const val MAX_CONTENT_LENGTH = 1_000

        fun create(noteId: String, createdBy: String, content: String) = NoteAgenda(noteId, createdBy, content)
    }
}
