package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.ProposalKind

data class ProjectKnowledgeSnapshot(
    val projectId: String,
    val description: String?,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val items: List<Item>,
    val relations: List<Relation>,
    val evidence: List<Evidence>,
) {
    data class Item(
        val reference: KnowledgeReference,
        val kind: ProposalKind,
        val content: String,
        val current: Boolean,
        val taskStatus: KnowledgeTaskStatus?,
        val assigneeText: String?,
        val dueText: String?,
        val evidence: List<String>,
    )
    data class Relation(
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
    data class Evidence(
        val id: String,
        val noteId: String,
        val segmentId: String,
        val text: String,
        val originalProposalRef: ProposalKey?,
    )

    fun current(): ProjectKnowledgeSnapshot {
        val currentItems = items.filter { it.current }
        val currentRelations = relations.filter { it.current }
        val usedEvidence = (currentItems.flatMap { it.evidence } + currentRelations.flatMap { it.evidence }).toSet()
        return copy(
            items = currentItems,
            relations = currentRelations,
            evidence = evidence.filter { it.id in usedEvidence },
        )
    }
}
