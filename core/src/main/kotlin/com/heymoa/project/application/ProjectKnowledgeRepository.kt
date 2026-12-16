package com.heymoa.project.application

import com.heymoa.analysis.domain.MeetingReviewItemRecord
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.ProjectDecision
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision

interface ProjectKnowledgeRepository {
    fun findNode(projectId: String, itemId: String): MeetingReviewItemRecord?

    fun saveNode(node: MeetingReviewItemRecord)
    fun findDecision(projectId: String, decisionId: String): ProjectDecision?
    fun saveDecision(decision: ProjectDecision, approvalVersion: Long)
    fun saveDecisionRevision(decision: ProjectDecision, changedBy: String?)
    fun findTask(projectId: String, taskId: String): ProjectTask?
    fun saveTask(task: ProjectTask): ProjectTask
    fun saveTaskRevision(revision: ProjectTaskRevision): ProjectTaskRevision
    fun saveRelation(relation: KnowledgeRelation): KnowledgeRelation

    fun findOpenLedgerRelations(
        approvalId: String,
        source: KnowledgeEndpoint,
        target: KnowledgeEndpoint,
        kind: String,
    ): List<KnowledgeRelation>

    fun approvedEndpoints(noteId: String): Map<String, KnowledgeEndpoint>
}
