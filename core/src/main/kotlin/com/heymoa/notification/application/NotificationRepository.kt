package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification
import java.time.Instant

interface NotificationRepository {
    /** 반환값이 id·감사 시각이 채워진 모델이다. 넘긴 인스턴스는 바뀌지 않는다. */
    fun save(notification: Notification): Notification

    /** 새 알림을 넣고 그 id 를 돌려준다. 같은 사용자에게 같은 `dedupeKey` 의 행이 이미 있으면 넣지 않고 null 이다(예외가 아니다). */
    fun insertIfAbsent(notification: Notification): String?

    fun findById(id: String): Notification?

    fun findByIdForUpdate(id: String): Notification?

    /** [userId] 의 안 읽은 알림 중 [upTo] 까지 만든 것을 [now] 로 읽음 처리한다. 바뀐 행 수. */
    fun markAllRead(userId: String, upTo: Instant, now: Instant): Int
}
