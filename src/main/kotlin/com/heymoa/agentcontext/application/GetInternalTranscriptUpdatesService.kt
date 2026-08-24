package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import com.heymoa.agentcontext.infra.InternalTranscriptSyncProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** heymoa-ai 가 폴링하는 discovery — 어느 노트에 일이 있나만 답합니다 (내부 API — 인증 주체 없음). */
@Service
class GetInternalTranscriptUpdatesService(
    private val queryDao: InternalTranscriptSyncQueryDao,
    private val properties: InternalTranscriptSyncProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(): List<InternalTranscriptUpdateProjection> =
        queryDao.findActiveAndRecentlyEnded(properties.recentlyEndedWindow)
}
