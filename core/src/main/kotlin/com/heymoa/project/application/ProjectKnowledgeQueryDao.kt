package com.heymoa.project.application

import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.project.application.dto.KnowledgeChange
import com.heymoa.project.application.dto.KnowledgeSources
import com.heymoa.project.application.dto.MeetingRecordChange
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.ProposalKind

interface ProjectKnowledgeQueryDao {
    fun items(projectId: String): List<ProjectKnowledgeItem>

    fun nodeOrigins(projectId: String, itemIds: Collection<String>): List<KnowledgeNodeOrigin>

    fun taskOrigins(projectId: String, taskIds: Collection<String>): Map<String, ReviewOriginalProposalRef>

    fun itemPage(
        projectId: String,
        currentOnly: Boolean,
        after: String?,
        limit: Int,
        kind: ProposalKind? = null,
        noteIds: Set<String>? = null,
        withEvidence: Boolean = true,
    ): List<ProjectKnowledgeItem>

    fun rankedNodes(
        projectId: String,
        references: List<KnowledgeReference>,
        currentOnly: Boolean,
        kind: ProposalKind?,
        noteIds: Set<String>?,
        limit: Int,
    ): List<ProjectKnowledgeItem>

    fun changes(projectId: String, since: Long?, after: String?, limit: Int): List<KnowledgeChange>

    fun meetingRecordChanges(projectId: String, since: Long, after: String?, limit: Int): List<MeetingRecordChange>

    fun unversionedCeiling(projectId: String, current: Long): Long

    fun itemExists(
        projectId: String,
        itemId: String,
        currentOnly: Boolean,
        kind: ProposalKind? = null,
        noteIds: Set<String>? = null,
    ): Boolean

    fun relations(projectId: String): List<ProjectKnowledgeRelation>

    fun relationsOfItem(
        projectId: String,
        itemId: String,
        after: String?,
        limit: Int,
        noteIds: Set<String>? = null,
        withEvidence: Boolean = true,
    ): List<ProjectKnowledgeRelation>

    fun relationOfItemExists(
        projectId: String,
        itemId: String,
        relationId: String,
        noteIds: Set<String>? = null,
    ): Boolean

    fun evidenceOfItemExists(projectId: String, itemId: String, evidenceId: String, noteIds: Set<String>?): Boolean

    fun evidence(projectId: String): List<ProjectKnowledgeEvidence>

    /** ID 를 먼저 모읍니다. 합집합을 근거 표 `WHERE` 의 서브쿼리로 걸면 플래너가 프로젝트의 근거를 전부 훑습니다. */
    fun evidenceIdsOfItem(projectId: String, itemId: String): Set<String>

    fun evidenceIdsPage(
        projectId: String,
        itemId: String,
        noteIds: Set<String>?,
        after: String?,
        limit: Int,
    ): List<String>

    fun sourcePage(
        projectId: String,
        itemId: String,
        noteIds: Set<String>?,
        after: String?,
        limit: Int,
    ): List<KnowledgeNodeOrigin>

    fun evidenceByIds(
        projectId: String,
        evidenceIds: Collection<String>,
        after: String?,
        limit: Int,
    ): List<ProjectKnowledgeEvidence>

    fun existingItemIds(projectId: String, itemIds: Collection<String>, noteIds: Set<String>? = null): Set<String>

    fun itemsByIds(
        projectId: String,
        itemIds: Collection<String>,
        withEvidence: Boolean = true,
        noteIds: Set<String>? = null,
    ): List<ProjectKnowledgeItem>

    fun sources(
        workspaceId: String,
        items: Collection<KnowledgeReference>,
        relationIds: Collection<String>,
        noteIds: Collection<String>,
    ): KnowledgeSources

    fun relationsTouching(
        projectId: String,
        itemIds: Collection<String>,
        direction: RelationDirection,
        kinds: Collection<String>,
        currentOnly: Boolean,
        limit: Int,
        after: String? = null,
        noteIds: Set<String>? = null,
    ): List<ProjectKnowledgeRelation>
}
