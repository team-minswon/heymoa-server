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

    /** 준 ID 중 이 프로젝트 노드의 내용과 출처(확정한 회의·시각·종료 시각). 노드 범위는 [items] 와 같고 할 일은 담지 않는다. */
    fun nodeOrigins(projectId: String, itemIds: Collection<String>): List<KnowledgeNodeOrigin>

    /** 준 할 일 중 확정 때 검토 항목에서 만들어진 것의 원래 명제. 사람이 더한 항목이나 공개 경로로 만든 할 일은 빠진다. */
    fun taskOrigins(projectId: String, taskIds: Collection<String>): Map<String, ReviewOriginalProposalRef>

    /** 항목 ID 오름차순 한 페이지. `after` 다음부터 `limit` 개를 DB 에서 자른다. [kind] 가 있으면 그 종류만. */
    fun itemPage(
        projectId: String,
        currentOnly: Boolean,
        after: String?,
        limit: Int,
        kind: ProposalKind? = null,
        noteIds: Set<String>? = null,
        withEvidence: Boolean = true,
    ): List<ProjectKnowledgeItem>

    /** 지정한 판·종류·원본 범위를 통과한 노드를 입력 순서로 제한 조회합니다. */
    fun rankedNodes(
        projectId: String,
        references: List<KnowledgeReference>,
        currentOnly: Boolean,
        kind: ProposalKind?,
        noteIds: Set<String>?,
        limit: Int,
    ): List<ProjectKnowledgeItem>

    /**
     * 승인 판 [since] 뒤에 생기거나 바뀌거나 끝난 항목을, ID 오름차순으로 `after` 다음부터 `limit` 개 냅니다. 노드는 확정한
     * 판이나 끝낸 확정의 판이, 할 일은 판 이력의 승인 판이 [since] 보다 크면 나옵니다. [since] 가 null 이면 모든 항목입니다.
     */
    fun changes(projectId: String, since: Long?, after: String?, limit: Int): List<KnowledgeChange>

    /**
     * 승인 판 [since] 뒤에 승인된 회의록 전용 항목(포함 · 결정·할 일 · 프로젝트 반영 안 함, APP-1459)을 ID 오름차순으로 `after`
     * 다음부터 `limit` 개 냅니다. 검토본은 승인 뒤 바뀌지 않아 승인 판만 봅니다. 노트가 지워진 승인의 항목은 검토본과 함께 사라져
     * 나오지 않습니다.
     */
    fun meetingRecordChanges(projectId: String, since: Long, after: String?, limit: Int): List<MeetingRecordChange>

    /**
     * 승인 판 칼럼이 없는 사람의 할 일 판이 놓일 수 있는 가장 높은 판입니다. 그런 판이 없으면 0 입니다. 그 판들은 칼럼이 생긴
     * 뒤의 사람 판보다 앞서므로, 그중 가장 낮은 판의 바로 아래이고 아직 없으면 [current] 입니다.
     */
    fun unversionedCeiling(projectId: String, current: Long): Long

    /** 커서가 그 조회가 보는 집합 안에 있나. 없는 커서를 첫 페이지로 흘려보내지 않기 위한 확인이다. */
    fun itemExists(
        projectId: String,
        itemId: String,
        currentOnly: Boolean,
        kind: ProposalKind? = null,
        noteIds: Set<String>? = null,
    ): Boolean

    fun relations(projectId: String): List<ProjectKnowledgeRelation>

    /** 그 항목에 닿은 관계의 한 페이지. 방향을 가리지 않는다. */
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

    /**
     * 그 항목 자신의 근거와, 그 항목에 닿은 **모든** 관계의 근거를 합친 ID 집합.
     *
     * **ID 를 먼저 모은다.** 합집합을 근거 표의 `WHERE` 에 서브쿼리로 걸면 플래너가 그 조건을 필터로
     * 밀어, 프로젝트의 근거를 ID 순으로 전부 훑으며 맞는 것을 고른다. 만 개 규모에서 실측으로 확인했다.
     */
    fun evidenceIdsOfItem(projectId: String, itemId: String): Set<String>

    /** 직접 인용과 인접 관계의 근거 ID를 각각 DB에서 자른 뒤 합칩니다. */
    fun evidenceIdsPage(
        projectId: String,
        itemId: String,
        noteIds: Set<String>?,
        after: String?,
        limit: Int,
    ): List<String>

    /** 승인된 검토 항목의 출처만 ID 순으로 제한 조회합니다. 할 일의 원래 검토 항목도 포함합니다. */
    fun sourcePage(
        projectId: String,
        itemId: String,
        noteIds: Set<String>?,
        after: String?,
        limit: Int,
    ): List<KnowledgeNodeOrigin>

    /** 준 ID 의 근거를 ID 오름차순 한 페이지로. [evidenceIdsOfItem] 이 모은 집합을 받는다. */
    fun evidenceByIds(
        projectId: String,
        evidenceIds: Collection<String>,
        after: String?,
        limit: Int,
    ): List<ProjectKnowledgeEvidence>

    /** 준 ID 중 이 프로젝트에 실제로 있는 것. frontier 에 섞인 남의 항목을 가려낸다. */
    fun existingItemIds(projectId: String, itemIds: Collection<String>, noteIds: Set<String>? = null): Set<String>

    /**
     * 준 ID 의 항목. 판 여부를 가리지 않는다 — 상세 조회는 지난 판의 항목도 내고, 확장 조회의
     * 끝점도 마찬가지다. **부르는 쪽이 ID 수를 제한한다** — 확장의 끝점은 관계 수의 두 배 이하이고
     * 그 관계 수는 `project-knowledge.traversal` 이 묶는다.
     */
    fun itemsByIds(
        projectId: String,
        itemIds: Collection<String>,
        withEvidence: Boolean = true,
        noteIds: Set<String>? = null,
    ): List<ProjectKnowledgeItem>

    /**
     * 준 항목·관계가 나온 회의와, 그 회의들과 [noteIds] 의 제목. 할 일은 **준 판**을 누가 썼는지도 본다 — 최신 판을 보면
     * 조회와 이 호출 사이에 멤버가 고쳤을 때 응답의 판과 작성자가 어긋난다. **워크스페이스로 묶는다** — 모든 회의를 노트의
     * 프로젝트로 걸러, 남의 워크스페이스 ID 가 섞여 와도 그 회의는 나오지 않는다.
     */
    fun sources(
        workspaceId: String,
        items: Collection<KnowledgeReference>,
        relationIds: Collection<String>,
        noteIds: Collection<String>,
    ): KnowledgeSources

    /** 준 항목들이 그 방향의 끝점인 관계를 ID 오름차순으로 `limit` 개까지. 확장 한 홉이다. */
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
