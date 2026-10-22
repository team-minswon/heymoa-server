package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationType
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

/**
 * 알림 요청 하나를 정책 표(`NotificationKind`)와 사용자 설정에 따라 웹 알림 행으로 만든다(PRO-67 I07).
 *
 * **동기 리스너다** — 발행한 트랜잭션 안에서 돈다. 초대는 여기서 던지면 초대 생성도 롤백되는 의미를 쓴다(직접 호출하던 때와 같다).
 *
 * - 웹으로 받지 않으면(선택 종류를 끄거나 알림 모두 끄기) 행을 만들지 않는다. 꺼져 있던 동안의 사건은 켜도 소급해서 만들지 않는다.
 *   필수 종류는 설정을 보지 않는다.
 * - 같은 `dedupeKey` 의 두 번째 요청은 행을 만들지 않는다(`(user_id, dedupe_key)` 유일 제약 + `ON CONFLICT DO NOTHING`).
 * - 메일은 여기서 만들지 않는다. 지금 메일이 있는 종류는 각자 길이 있다 — 초대는 outbox(`InvitationEmailConsumer`), 중지 회의
 *   메일은 후속 행 스케줄러, 문의 답변은 outbox(`SendInquiryAnsweredMailService`). 메일을 디스패처로 접수하는 종류가 생기면 그때 메일 분기(이메일 없음 `reason=no_email` 포함)를 더한다.
 */
@Component
class NotificationDispatcher(
    private val notificationRepository: NotificationRepository,
    private val settings: NotificationSettingsHandler,
    private val productEvents: ProductEvents,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(request: NotificationRequested) {
        val kind = NotificationKind.valueOf(request.kind)
        // 웹 채널이 있는 종류는 알림 행의 종류이기도 하다 — 없으면 정책 표와 행 종류가 어긋난 코드 오류다
        if (NotificationChannel.WEB !in kind.policy.channels) return
        val type = NotificationType.valueOf(kind.name)
        // 수신자는 행위자가 아니라 대상이다. 건너뜀은 행이 없어 원인 자원 id 로 가린다
        if (!settings.receives(request.recipientUserId, kind, NotificationChannel.WEB)) {
            log.info(
                "알림 생성 건너뜀: targetUserId={}, type={}, resourceId={}, reason=muted",
                request.recipientUserId,
                type,
                request.resourceId,
            )
            return
        }
        val notificationId = notificationRepository.insertIfAbsent(
            Notification.create(request.recipientUserId, type, request.resourceId, request.payload, request.dedupeKey),
        )
        if (notificationId == null) {
            log.info(
                "알림 생성 건너뜀: targetUserId={}, type={}, resourceId={}, reason=duplicate",
                request.recipientUserId,
                type,
                request.resourceId,
            )
            return
        }
        // 발행한 트랜잭션이 롤백되면 행도 없다. 커밋된 뒤에만 남긴다
        afterCommit {
            log.info(
                "알림 생성 완료: notificationId={}, targetUserId={}, type={}, resourceId={}",
                notificationId,
                request.recipientUserId,
                type,
                request.resourceId,
            )
        }
        hints.publishAfterCommit(UserEventHint.NotificationsChanged(request.recipientUserId))
        productEvents.record(
            ProductEvent(
                ProductEventName.NOTIFICATION_CREATED,
                request.recipientUserId,
                request.workspaceId,
                mapOf("type" to type.name.lowercase()),
            ),
        )
    }
}
