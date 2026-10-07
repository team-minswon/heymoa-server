package com.heymoa.note.domain

import java.time.Instant

/**
 * 회의 전·중에 사람이 만드는 사전 안건. 회의 분석 요청의 입력으로만 쓰이고 검토본·프로젝트 지식에 들어가지 않는다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `NoteAgendaEntity` 가 한다(APP-978). [id] 와 감사 시각은 저장 전에는 null 이고
 * 저장소의 `save` 가 돌려준 인스턴스에 채워진다. 변경 감지로 저장되지 않으니 [edit] 한 서비스가 `save` 를 명시한다.
 */
class NoteAgenda private constructor(
    val id: String?,
    val noteId: String,
    val createdBy: String,
    content: String,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var content: String = content
        private set

    init {
        require(content.isNotBlank()) { "안건 내용은 비울 수 없습니다." }
    }

    fun edit(next: String) {
        require(next.isNotBlank()) { "안건 내용은 비울 수 없습니다." }
        content = next
    }

    companion object {
        const val MAX_CONTENT_LENGTH = 1_000

        fun create(noteId: String, createdBy: String, content: String) =
            NoteAgenda(null, noteId, createdBy, content, null, null)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다 — 새 안건은 만들 수 없다. */
        fun restore(
            id: String,
            noteId: String,
            createdBy: String,
            content: String,
            createdAt: Instant,
            updatedAt: Instant,
        ) = NoteAgenda(id, noteId, createdBy, content, createdAt, updatedAt)
    }
}
