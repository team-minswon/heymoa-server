package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 히스토리의 `scope`·`refs`를 읽을 때 다시 확인한다.
 *
 * 대화가 노트를 참조하지 않아 노트 삭제는 그 노트만 본 대화만 지운다(APP-1409). 다른 범위도 본 대화의 JSONB에는 죽은 id가
 * 남는다. 존재·권한을 다시 보고 제목을 지운다.
 *
 * 삭제와 권한 상실을 같은 값으로 접는다 — 갈라 표시하면 존재가 샌다
 * (`product/definition`: "권한 밖 자료가 있었다는 사실도 빈자리나 오류로 드러내지 않는다").
 */
@Component
class ScopeRefResolver(private val scopeQueryDao: ScopeQueryDao) {
    /** 대화 하나의 모든 행을 한 번에 준다 — 행마다 부르면 메시지 수만큼 쿼리가 난다. */
    @Transactional(readOnly = true)
    fun resolveAll(workspaceId: String, batches: List<List<ScopeRef>?>): List<List<ScopeRef>?> {
        val noteIds = batches.filterNotNull().flatten().filter { it.kind == ScopeRefKind.NOTE }.map { it.id }.toSet()
        val projectIds =
            batches.filterNotNull().flatten().filter { it.kind == ScopeRefKind.PROJECT }.map { it.id }.toSet()
        if (noteIds.isEmpty() && projectIds.isEmpty()) return batches

        val titles = buildMap {
            scopeQueryDao.findNotesWithin(workspaceId, noteIds).forEach { put(ScopeRefKind.NOTE to it.id, it.title) }
            scopeQueryDao.findProjectsWithin(workspaceId, projectIds)
                .forEach { put(ScopeRefKind.PROJECT to it.id, it.title) }
        }
        return batches.map { batch -> batch?.map { it.copy(title = titles[it.kind to it.id]) } }
    }
}
