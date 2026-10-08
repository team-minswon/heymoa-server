package com.heymoa.project.infra.persistence

import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated

/** 관계 끝점의 JPA 매핑. 관계 엔티티가 `source_*`·`target_*` 로 열 이름을 덮어쓴다. 도메인 값은 [KnowledgeEndpoint] 다. */
@Embeddable
data class KnowledgeEndpointEmbeddable(
    @Enumerated(EnumType.STRING) @Column(name = "kind", length = 8, nullable = false)
    val kind: KnowledgeEndpointKind,
    @Column(name = "id", length = 13, nullable = false) val id: String,
) {
    fun toDomain() = KnowledgeEndpoint(kind, id)

    companion object {
        fun from(endpoint: KnowledgeEndpoint) = KnowledgeEndpointEmbeddable(endpoint.kind, endpoint.id)
    }
}
