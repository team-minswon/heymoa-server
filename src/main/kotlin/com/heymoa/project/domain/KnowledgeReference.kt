package com.heymoa.project.domain

data class KnowledgeReference(val itemId: String, val revision: Long) {
    init {
        require(revision > 0)
    }
}

enum class KnowledgeTaskStatus { OPEN, COMPLETED, CANCELLED }
