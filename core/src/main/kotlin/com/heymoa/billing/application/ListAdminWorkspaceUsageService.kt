package com.heymoa.billing.application

import com.heymoa.billing.application.dto.AdminWorkspaceUsageItem
import com.heymoa.billing.application.dto.AdminWorkspaceUsagePage
import com.heymoa.user.application.OperatorAccessHandler
import com.heymoa.workspace.application.AdminWorkspaceDao
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class ListAdminWorkspaceUsageService(
    private val operators: OperatorAccessHandler,
    private val workspaces: AdminWorkspaceDao,
    private val usageQuery: RecordingUsageQueryHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(
        operatorUserId: String,
        afterCreatedAt: Instant?,
        afterId: String?,
        limit: Int,
    ): AdminWorkspaceUsagePage {
        operators.require(operatorUserId)
        val page = workspaces.findPage(afterCreatedAt, afterId, limit + 1)
        val hasMore = page.size > limit
        val pageItems = page.take(limit)
        val members = workspaces.findMembers(pageItems.map { it.workspaceId }).groupBy { it.workspaceId }
        val items = pageItems.map {
            AdminWorkspaceUsageItem(it, usageQuery.usageOf(it.workspaceId), members[it.workspaceId].orEmpty())
        }
        log.info(
            "운영자 조회 완료: userId={}, target=workspaces-usage, count={}, memberCount={}",
            operatorUserId,
            items.size,
            items.sumOf { it.members.size },
        )
        return AdminWorkspaceUsagePage(items, hasMore)
    }
}
