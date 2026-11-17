package com.heymoa.project.domain

enum class KnowledgeEndpointKind { NODE, TASK }

data class KnowledgeEndpoint(val kind: KnowledgeEndpointKind, val id: String)
