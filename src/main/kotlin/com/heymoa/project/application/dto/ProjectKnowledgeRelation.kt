package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeReference

data class ProjectKnowledgeRelation(
    val id: String,
    val source: KnowledgeReference,
    val target: KnowledgeReference,
    val kind: String,
    val label: String,
    val definitionVersion: Long,
    val reason: String?,
    val conditions: String?,
    val current: Boolean,
    val evidence: List<String>,
)
