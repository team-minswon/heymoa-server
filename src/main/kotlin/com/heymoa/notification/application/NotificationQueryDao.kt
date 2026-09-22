package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationProjection
import java.time.Instant

interface NotificationQueryDao {
    /**
     * 최근 순. 커서는 **`(createdAt, id)` 복합**이고 없으면 처음부터다.
     *
     * 내림차순이라 「뒤」가 더 오래된 쪽이다. 둘 중 하나만 오면 커서가 없는 것으로 본다 —
     * 반쪽 커서로 자르면 같은 시각의 알림이 조용히 빠진다.
     */
    fun findRecentByUserId(
        userId: String,
        limit: Long,
        afterCreatedAt: Instant? = null,
        afterId: String? = null,
    ): List<NotificationProjection>

    /** 안 읽은 수. **목록과 같은 조인**을 건다 — 셀 수 있는 것과 보여줄 수 있는 것이 같아야 한다. */
    fun countUnreadByUserId(userId: String): Long
}
