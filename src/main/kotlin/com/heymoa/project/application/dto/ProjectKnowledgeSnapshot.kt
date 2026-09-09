package com.heymoa.project.application.dto

data class ProjectKnowledgeSnapshot(
    val projectId: String,
    val description: String?,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val items: List<ProjectKnowledgeItem>,
    val relations: List<ProjectKnowledgeRelation>,
    val evidence: List<ProjectKnowledgeEvidence>,
) {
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
