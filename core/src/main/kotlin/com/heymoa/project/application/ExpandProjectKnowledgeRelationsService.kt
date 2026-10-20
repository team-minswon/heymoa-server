package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeRelationsQuery
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsResult
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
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
    private val traversal: ProjectKnowledgeTraversalHandler,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        query: ProjectKnowledgeRelationsQuery,
    ): ProjectKnowledgeRelationsResult {
        traversal.requireWithinBudget(query)
        val project = read.requireProject(requestedBy, workspaceId, projectId, query.approvalVersion)
        val frontier = query.itemIds.toSet()
        // 하나라도 이 프로젝트 밖이면 부분 성공이 아니라 전체 거절이다. 섞어 주면 부르는 쪽이
        // 「관계 없음」으로 잘못 답한다. scope 밖과 없음을 가르지 않는다 — 남의 프로젝트에 그
        // 항목이 있다는 사실을 흘리지 않고, 다음 행동도 목록에서 다시 고르기로 같다.
        if (dao.existingItemIds(projectId, frontier).size != frontier.size) {
            throw ProjectKnowledgeItemNotFoundException()
        }
        return traversal.traverse(projectId, frontier, query, project.approvalVersion)
    }
}
