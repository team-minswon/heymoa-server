package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import com.heymoa.agentcontext.infra.InternalTranscriptSyncProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetInternalTranscriptUpdatesService(
    private val queryDao: InternalTranscriptSyncQueryDao,
    private val properties: InternalTranscriptSyncProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(followedNoteIds: List<String> = emptyList()): List<InternalTranscriptUpdateProjection> =
        queryDao.findActiveAndRecentlyEnded(properties.recentlyEndedWindow, followedNoteIds.toSet())
}
