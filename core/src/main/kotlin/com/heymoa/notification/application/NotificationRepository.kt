package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification
import java.time.Instant

interface NotificationRepository {
    /** 반환값이 id·감사 시각이 채워진 모델이다. 넘긴 인스턴스는 바뀌지 않는다. */
    fun save(notification: Notification): Notification

    fun findById(id: String): Notification?

    fun findByIdForUpdate(id: String): Notification?

    /** [userId] 의 안 읽은 알림 중 [upTo] 까지 만든 것을 [now] 로 읽음 처리한다. 바뀐 행 수. */
    fun markAllRead(userId: String, upTo: Instant, now: Instant): Int
}
