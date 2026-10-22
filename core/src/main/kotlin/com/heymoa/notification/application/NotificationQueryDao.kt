package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationFilter
import com.heymoa.notification.application.dto.NotificationProjection
import java.time.Instant

/**
 * 알림 목록과 안 읽은 개수. **둘은 같은 기준**으로 고른다 — 셀 수 있는 것과 보여줄 수 있는 것이 다르면 배지가 안 꺼진다.
 *
 * 원본(초대 등)을 inner join 하지 않는다(APP-1337). 알림은 원본이 지워져도 남고, 초대 알림만 처리 상태와 초대자 이름을 outer join 으로
 * 붙인다. [withNewTypes] 가 거짓이면(스키마 표식이 없는 옛 web 번들) 옛 기준 그대로 원본이 살아 있는 초대 알림만 고른다 — 옛 번들은
 * 초대 정보를 필수로 읽어서, 새 종류나 원본 없는 행을 만나면 목록 전체를 못 그린다.
 */
interface NotificationQueryDao {
    /**
     * 최근 순. 커서는 **`(createdAt, id)` 복합**이고 없으면 처음부터다. 필터는 커서와 [limit] 보다 먼저 적용한다.
     *
     * 내림차순이라 「뒤」가 더 오래된 쪽이다. 둘 중 하나만 오면 커서가 없는 것으로 본다 —
     * 반쪽 커서로 자르면 같은 시각의 알림이 조용히 빠진다.
     */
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
