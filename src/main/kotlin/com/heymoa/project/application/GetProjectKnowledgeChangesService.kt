package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeChangesResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 승인 판 `since` 뒤에 바뀐 승인 지식입니다. heymoa-ai 가 색인에서 바뀐 것만 따라잡을 때 씁니다.
 *
 * 이어 읽기는 첫 쪽이 본 판에 고정됩니다. 그 사이 판이 오르면 충돌이고, 처음부터 다시 읽어야 합니다. 승인 판 칼럼이 없던 때의
 * 사람 할 일 판보다 앞선 `since` 는 무엇이 바뀌었는지 알 수 없으므로 전체를 돌려줍니다.
 */
@Service
class GetProjectKnowledgeChangesService(
    private val read: ReadProjectKnowledgeHandler,
    private val dao: ProjectKnowledgeQueryDao,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        since: Long,
        cursor: Pair<Long, String>?,
        limit: Int,
    ): ProjectKnowledgeChangesResult {
        val project = read.requireProject(requestedBy, workspaceId, projectId, cursor?.first)
        val full = since < dao.unversionedCeiling(projectId, project.approvalVersion)
        val page = dao.changes(projectId, since.takeUnless { full }, cursor?.second, limit + 1).toKnowledgePage(limit) {
            it.itemId
        }
        val (ended, changed) = page.items.partition { it.ended }
        return ProjectKnowledgeChangesResult(
            project.approvalVersion,
            dao.itemsByIds(projectId, changed.map { it.itemId }),
            ended.map { it.itemId },
            page.nextAfterId,
        )
    }
}
