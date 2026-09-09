package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeReference
import com.querydsl.core.annotations.QueryProjection

data class ProjectKnowledgeRelation @QueryProjection constructor(
    val id: String,
    val source: KnowledgeReference,
    val target: KnowledgeReference,
    val kind: String,
    val label: String,
    val definitionVersion: Long,
    val reason: String,
    val conditions: String?,
    val current: Boolean,
    val evidence: List<String>,
)
