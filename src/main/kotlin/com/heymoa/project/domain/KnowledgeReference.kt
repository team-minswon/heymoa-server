package com.heymoa.project.domain

import jakarta.persistence.Column
import jakarta.persistence.Embeddable

@Embeddable
data class KnowledgeReference(
    @Column(name = "item_id", length = 13, nullable = false) val itemId: String,
    @Column(name = "revision", nullable = false) val revision: Long,
) {
    init {
        require(revision > 0)
    }
}

enum class KnowledgeTaskStatus { OPEN, COMPLETED, CANCELLED }
