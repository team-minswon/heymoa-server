package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentKnowledgeSource
import com.heymoa.agentcontext.application.dto.AgentKnowledgeSourceQuery
import com.heymoa.agentcontext.application.dto.AgentSpeaker
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.project.application.toKnowledgePage
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentKnowledgeSourceService(
    private val read: ReadAgentKnowledgeHandler,
    private val knowledge: ProjectKnowledgeQueryDao,
    private val transcripts: InternalTranscriptSyncQueryDao,
    private val speakers: AgentSpeakerHandler,
    private val properties: AgentQueryProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        projectId: String,
        itemId: String,
        noteIds: Set<String>?,
        query: AgentKnowledgeSourceQuery,
    ): AgentKnowledgeSource {
        val relationLimit = query.relationLimit ?: properties.defaultLimit
        val evidenceLimit = query.evidenceLimit ?: properties.evidencePageSize
        val sourceLimit = query.sourceLimit ?: properties.defaultLimit
        if (relationLimit !in 1..properties.maxLimit || evidenceLimit !in 1..properties.evidencePageSize ||
            sourceLimit !in 1..properties.maxLimit || (query.revision != null && query.revision < 1) ||
            ((query.afterRelationId != null || query.afterEvidenceId != null) && query.approvalVersion == null)
        ) {
            throw AgentQueryInvalidException()
        }
        val project = read.project(projectId, query.approvalVersion)
        val item = read.item(projectId, itemId, query.revision, noteIds)
        if (query.afterRelationId != null &&
            !knowledge.relationOfItemExists(projectId, itemId, query.afterRelationId, noteIds)
        ) {
            throw ProjectKnowledgePageInvalidException()
        }
        if (query.afterEvidenceId != null &&
            !knowledge.evidenceOfItemExists(projectId, itemId, query.afterEvidenceId, noteIds)
        ) {
            throw ProjectKnowledgePageInvalidException()
        }
        val relations = knowledge.relationsOfItem(
            projectId,
            itemId,
            query.afterRelationId,
            relationLimit + 1,
            noteIds,
            false,
        )
            .toKnowledgePage(relationLimit) { it.id }
        val ids = knowledge.evidenceIdsPage(projectId, itemId, noteIds, query.afterEvidenceId, evidenceLimit + 1)
        val evidence = knowledge.evidenceByIds(projectId, ids, null, evidenceLimit + 1)
            .toKnowledgePage(evidenceLimit) { it.id }
        val origins = knowledge.sourcePage(projectId, itemId, noteIds, query.afterSourceItemId, sourceLimit + 1)
            .toKnowledgePage(sourceLimit) { it.itemId }
        val people = mutableMapOf<String, AgentSpeaker>()
        evidence.items.groupBy { it.noteId }.forEach { (noteId, rows) ->
            val segments = transcripts.findSegmentsByIds(noteId, rows.map { it.segmentId })
            people += speakers.read(noteId, segments)
        }
        return AgentKnowledgeSource(project.approvalVersion, item, relations, evidence, origins, people)
    }
}
