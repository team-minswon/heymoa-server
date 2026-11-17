package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationFilter
import com.heymoa.notification.application.dto.NotificationProjection
import java.time.Instant

/** [withNewTypes] 가 거짓이면(스키마 표식이 없는 옛 web 번들) 원본이 살아 있는 초대 알림만 고릅니다. 옛 번들은 초대 정보를 필수로 읽습니다. */
interface NotificationQueryDao {
    fun findRecentByUserId(
        userId: String,
        limit: Long,
        afterCreatedAt: Instant? = null,
        afterId: String? = null,
        filter: NotificationFilter = NotificationFilter.ALL,
        withNewTypes: Boolean = false,
        now: Instant,
    ): List<NotificationProjection>

    fun countUnreadByUserId(userId: String, withNewTypes: Boolean = false): Long
}
