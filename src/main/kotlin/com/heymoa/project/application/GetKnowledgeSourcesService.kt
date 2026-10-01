package com.heymoa.project.application

import com.heymoa.project.application.dto.KnowledgeSources
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 지식 항목·관계가 나온 회의를 읽는다. 목록·상세·확장 조회의 결과에 「어느 회의에서」를 붙이려고 따로 부른다 —
 * 그 조회들의 결과 모양은 ai 요청 본문과 나눠 쓰고 있어 회의를 더하면 저장된 요청을 다시 읽는 쪽까지 바뀐다.
 *
 * 회의는 확정 뒤 바뀌지 않으므로 앞선 조회와 다른 트랜잭션이어도 어긋나지 않는다.
 */
@Service
class GetKnowledgeSourcesService(
    private val access: WorkspaceAccessHandler,
    private val dao: ProjectKnowledgeQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        items: Collection<KnowledgeReference>,
        relationIds: Collection<String> = emptyList(),
        noteIds: Collection<String> = emptyList(),
    ): KnowledgeSources {
        access.requireMember(workspaceId, requestedBy)
        return dao.sources(workspaceId, items, relationIds, noteIds)
    }
}
