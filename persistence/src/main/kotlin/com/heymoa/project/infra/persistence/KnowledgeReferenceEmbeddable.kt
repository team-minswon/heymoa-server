package com.heymoa.project.infra.persistence

import com.heymoa.shared.domain.KnowledgeReference
import jakarta.persistence.Column
import jakarta.persistence.Embeddable

/** 지식 항목 참조(항목 ID + 판)의 JPA 매핑. 요약 소스 엔티티가 열 이름을 덮어쓴다. 도메인 값은 [KnowledgeReference] 다. */
@Embeddable
data class KnowledgeReferenceEmbeddable(
    @Column(name = "item_id", length = 13, nullable = false) val itemId: String,
    @Column(name = "revision", nullable = false) val revision: Long,
) {
    fun toDomain() = KnowledgeReference(itemId, revision)

    companion object {
        fun from(reference: KnowledgeReference) = KnowledgeReferenceEmbeddable(reference.itemId, reference.revision)
    }
}
