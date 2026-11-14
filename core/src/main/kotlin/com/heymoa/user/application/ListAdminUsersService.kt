package com.heymoa.user.application

import com.heymoa.shared.application.TestTraffic
import com.heymoa.user.application.dto.AdminUserPage
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/** 운영자가 사용자 목록을 본다(APP-1615). 감사 로그에는 운영자 id 와 건수만 싣는다 — 이름·이메일은 싣지 않는다. */
@Service
class ListAdminUsersService(
    private val operators: OperatorAccessHandler,
    private val users: AdminUserDao,
    private val testTraffic: TestTraffic,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(
        operatorUserId: String,
        afterCreatedAt: Instant?,
        afterUserId: String?,
        limit: Int,
    ): AdminUserPage {
        operators.require(operatorUserId)
        // 한 줄 더 읽어 다음 쪽이 있는지 정한다
        val page = users.findPage(testTraffic.workspaceIds, afterCreatedAt, afterUserId, limit + 1)
        val hasMore = page.size > limit
        val items = page.take(limit)
        log.info("운영자 조회 완료: userId={}, target=users, count={}", operatorUserId, items.size)
        return AdminUserPage(items, hasMore)
    }
}
