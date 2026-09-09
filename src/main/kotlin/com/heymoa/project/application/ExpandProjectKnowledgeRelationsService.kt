package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeRelationsQuery
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsResult
import com.heymoa.project.application.dto.TraversedKnowledgeRelation
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.application.exception.ProjectKnowledgeTraversalInvalidException
import com.heymoa.project.infra.ProjectKnowledgeTraversalProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * frontier 항목 묶음에서 정해진 홉만큼 이어진 승인 관계와 그 끝점을 한 번에 읽는다.
 *
 * **재귀 CTE 를 쓰지 않는다** — 조회 DAO 는 Querydsl 이고 그것이 만드는 JPQL 에 CTE 문법이 없다.
 * 홉 상한이 있으므로 홉마다 질의 하나로 도는 편이 왕복 몇 번을 더 쓰는 대신 실행 계획을 홉별로
 * 읽을 수 있고, SQL 용 Q 타입 한 벌을 더 떠안지 않는다.
 */
@Service
class ExpandProjectKnowledgeRelationsService(
    private val read: ReadProjectKnowledgeHandler,
    private val dao: ProjectKnowledgeQueryDao,
    private val properties: ProjectKnowledgeTraversalProperties,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        query: ProjectKnowledgeRelationsQuery,
    ): ProjectKnowledgeRelationsResult {
        requireWithinBudget(query)
        val project = read.requireProject(requestedBy, workspaceId, projectId, query.approvalVersion)
        val frontier = query.itemIds.toSet()
        // 하나라도 이 프로젝트 밖이면 부분 성공이 아니라 전체 거절이다. 섞어 주면 부르는 쪽이
        // 「관계 없음」으로 잘못 답한다. scope 밖과 없음을 가르지 않는다 — 남의 프로젝트에 그
        // 항목이 있다는 사실을 흘리지 않고, 다음 행동도 목록에서 다시 고르기로 같다.
        if (dao.existingItemIds(projectId, frontier).size != frontier.size) {
            throw ProjectKnowledgeItemNotFoundException()
        }
        return traverse(projectId, frontier, query, project.approvalVersion)
    }

    /**
     * 설정 예산을 넘는 요청은 실행하지 않는다. 상한이 `application.yml` 정본이라 요청 DTO 의
     * 컴파일 상수 제약으로는 읽을 수 없어 여기서 본다. 나가는 응답은 형식 검증 실패와 같은 400 이다.
     */
    private fun requireWithinBudget(query: ProjectKnowledgeRelationsQuery) {
        if (query.hops > properties.maxHops ||
            query.limit > properties.maxRelations ||
            query.itemIds.size > properties.maxFrontier
        ) {
            throw ProjectKnowledgeTraversalInvalidException()
        }
    }

    private fun traverse(
        projectId: String,
        frontier: Set<String>,
        query: ProjectKnowledgeRelationsQuery,
        approvalVersion: Long,
    ): ProjectKnowledgeRelationsResult {
        val found = LinkedHashMap<String, TraversedKnowledgeRelation>()
        val visited = frontier.toMutableSet()
        var current = frontier
        var truncatedAtHop: Int? = null

        for (hop in 1..query.hops) {
            if (current.isEmpty()) break
            // 한 개 더 읽어 이 홉에서 상한을 넘는지 본다.
            val rows = dao.relationsTouching(
                projectId,
                current,
                query.direction,
                query.kinds,
                query.currentOnly,
                query.limit + 1,
            )
            // 이미 담은 관계는 다시 담지 않는다. 순환은 방문 집합이 멈추고 관계 자체는 안 지운다.
            //
            // **거르고 나서 빈손이 되는 일은 없다.** 중복은 전부 앞 홉이 담은 것이라 `found.size`
            // 를 넘지 못하고, `found.size` 는 `limit` 이하다. 그러니 `limit + 1` 행을 받았다면
            // 새 관계가 최소 `room + 1` 개 남아 아래 잘림 분기가 반드시 걸린다.
            val fresh = rows.filter { it.id !in found }
            val room = query.limit - found.size
            if (fresh.size > room) {
                fresh.take(room).forEach { found[it.id] = TraversedKnowledgeRelation(hop, it) }
                truncatedAtHop = hop
                break
            }
            fresh.forEach { found[it.id] = TraversedKnowledgeRelation(hop, it) }
            val next = fresh.flatMapTo(mutableSetOf()) { listOf(it.source.itemId, it.target.itemId) } - visited
            visited += next
            current = next
        }

        val endpoints = found.values.flatMapTo(mutableSetOf()) {
            listOf(it.relation.source.itemId, it.relation.target.itemId)
        }
        return ProjectKnowledgeRelationsResult(
            approvalVersion,
            found.values.toList(),
            // 끝점 항목도 근거 없이 나간다.
            dao.itemsByIds(projectId, endpoints, withEvidence = false),
            truncatedAtHop != null,
            truncatedAtHop,
        )
    }
}
