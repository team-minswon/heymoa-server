package com.heymoa.notification.application

import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * 모두 읽음(APP-1337). **[upTo] 까지 만든 내 알림만** 읽음으로 바꾼다 — 화면이 목록을 본 뒤 도착한 알림은 사람이 보지 않았으니 남긴다.
 * [upTo] 는 목록 응답의 서버 시각(`serverTime`)이고, 미래 값이 와도 지금보다 뒤는 보지 않는다. 이미 읽은 행은 건드리지 않아 멱등이다.
 */
@Service
class MarkAllNotificationsReadService(
    private val notificationRepository: NotificationRepository,
    private val clock: Clock,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 이번에 읽음으로 바뀐 행 수. */
    @Transactional
    operator fun invoke(userId: String, upTo: Instant): Int {
        val now = clock.instant()
        val changed = notificationRepository.markAllRead(userId, minOf(upTo, now), now)
        if (changed > 0) {
            hints.publishAfterCommit(UserEventHint.NotificationsChanged(userId))
            // 바뀐 것이 없는 호출(이미 다 읽음)은 남기지 않는다
            afterCommit { log.info("알림 모두 읽음 완료: userId={}, count={}", userId, changed) }
        }
        return changed
    }
}
