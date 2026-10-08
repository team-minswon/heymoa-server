package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalWorkspaceNoteProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** heymoa-ai의 agentic 검색 인덱스용 워크스페이스 노트 목록 (내부 API — 인증 주체 없음). */
@Service
class GetInternalWorkspaceNotesService(private val queryDao: InternalAgentContextQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String): List<InternalWorkspaceNoteProjection> =
        queryDao.findNotesByWorkspaceId(workspaceId)
}
