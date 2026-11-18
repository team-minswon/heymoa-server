package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RecordingUsageResult
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetRecordingUsageService(
    private val access: WorkspaceAccessHandler,
    private val usageQuery: RecordingUsageQueryHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): RecordingUsageResult {
        access.requireMember(workspaceId, userId)
        return usageQuery.usageOf(workspaceId)
    }
}
