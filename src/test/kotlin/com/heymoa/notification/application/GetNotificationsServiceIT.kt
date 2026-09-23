package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification
import com.heymoa.notification.infra.persistence.NotificationJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Instant

class GetNotificationsServiceIT(
    private val service: GetNotificationsService,
    private val notificationRepository: NotificationJpaRepository,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `같은 밀리초 알림을 첫 장부터 끝까지 중복과 누락 없이 넘긴다`() {
        val workspace = fixtures.workspace()
        val inviter = fixtures.user("초대자")
        val recipient = fixtures.user("수신자")
        val recipientId = requireNotNull(recipient.id)
        val ids = (1..101).map {
            val invitation = fixtures.invitation(workspace, requireNotNull(inviter.id), recipientId)
            requireNotNull(
                notificationRepository.save(
                    Notification.workspaceInvitation(recipientId, requireNotNull(invitation.id)),
                ).id,
            )
        }
        val sameMillisecond = Instant.parse("2026-09-23T00:00:00.123Z")
        jdbc.update(
            "update notifications set created_at = ? where user_id = ?",
            Timestamp.from(sameMillisecond),
            recipientId,
        )
        val orderedIds = ids.sortedDescending()

        val first = service(recipientId)
        assertThat(first.items.map { it.notificationId }).containsExactlyElementsOf(orderedIds.take(50))
        assertThat(first.hasMore).isTrue()
        assertThat(first.nextCreatedAt).isEqualTo(sameMillisecond)
        assertThat(first.nextNotificationId).isEqualTo(orderedIds[49])

        val middle = service(recipientId, first.nextCreatedAt, first.nextNotificationId)
        assertThat(middle.items.map { it.notificationId }).containsExactlyElementsOf(orderedIds.drop(50).take(50))
        assertThat(middle.hasMore).isTrue()
        assertThat(middle.nextNotificationId).isEqualTo(orderedIds[99])

        val last = service(recipientId, middle.nextCreatedAt, middle.nextNotificationId)
        assertThat(last.items.map { it.notificationId }).containsExactly(orderedIds.last())
        assertThat(last.hasMore).isFalse()
        assertThat(last.nextCreatedAt).isNull()
        assertThat(last.nextNotificationId).isNull()
        assertThat(first.unreadCount).isEqualTo(101)

        val empty = service(recipientId, sameMillisecond, orderedIds.last())
        assertThat(empty.items).isEmpty()
        assertThat(empty.hasMore).isFalse()
    }

    @Test
    fun `알림이 없는 사용자는 빈 첫 장과 다음 커서 없음으로 답한다`() {
        val recipientId = requireNotNull(fixtures.user("빈 수신자").id)

        val result = service(recipientId)

        assertThat(result.items).isEmpty()
        assertThat(result.unreadCount).isZero()
        assertThat(result.hasMore).isFalse()
        assertThat(result.nextCreatedAt).isNull()
        assertThat(result.nextNotificationId).isNull()
    }
}
