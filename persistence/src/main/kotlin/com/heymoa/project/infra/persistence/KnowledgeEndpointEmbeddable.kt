package com.heymoa.project.infra.persistence

import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated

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
