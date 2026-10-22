package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationFilter
import com.heymoa.notification.application.dto.NotificationsResult
import com.heymoa.notification.domain.Notification
import com.heymoa.notification.domain.NotificationType
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.LogCapture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Instant

/** 알림 읽기 모델(APP-1337). 원본과 무관한 목록, 필터, 같은 기준의 개수, 기준 시각 모두 읽음. */
class NotificationReadModelIT(
    private val getNotificationsService: GetNotificationsService,
    private val getUnreadNotificationCountService: GetUnreadNotificationCountService,
    private val markAllNotificationsReadService: MarkAllNotificationsReadService,
    private val notificationRepository: NotificationRepository,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `원본 초대가 지워져도 새 web 목록에는 payload 로 남고 옛 web 목록과 개수에서는 빠진다`() {
        val recipientId = requireNotNull(fixtures.user("수신자").id)
        val kept = fixtures.invitationNotification(recipientId)
        val workspace = fixtures.workspace("지워진팀")
        val inviterId = requireNotNull(fixtures.user("초대자").id)
        val invitationId = requireNotNull(fixtures.invitation(workspace, inviterId, recipientId).id)
        val orphan = notificationRepository.save(
            Notification.create(
                recipientId,
                NotificationType.WORKSPACE_INVITATION,
                invitationId,
                payload = mapOf("workspaceId" to workspace.id, "workspaceName" to "지워진팀"),
                dedupeKey = "WORKSPACE_INVITATION:$invitationId",
            ),
        )
        jdbc.update("delete from workspace_invitations where id = ?", invitationId)

        val modern = getNotificationsService(recipientId, withNewTypes = true)
        val legacy = getNotificationsService(recipientId)

        assertThat(modern.items.map { it.notificationId }).containsExactlyInAnyOrder(kept.id, orphan.id)
        val orphanItem = modern.items.single { it.notificationId == orphan.id }
        assertThat(orphanItem.invitation).isNull()
        assertThat(orphanItem.payload).containsEntry("workspaceName", "지워진팀")
        assertThat(modern.unreadCount).isEqualTo(2)
        // 옛 번들은 초대 정보를 필수로 읽는다 — 원본이 없는 행은 목록에도 개수에도 넣지 않는다
        assertThat(legacy.items.map { it.notificationId }).containsExactly(kept.id)
        assertThat(legacy.items).allSatisfy { assertThat(it.invitation).isNotNull() }
        assertThat(legacy.unreadCount).isEqualTo(1)
        assertThat(getUnreadNotificationCountService(recipientId)).isEqualTo(1)
        assertThat(getUnreadNotificationCountService(recipientId, withNewTypes = true)).isEqualTo(2)
    }

    @Test
    fun `안 읽은 개수와 안 읽음 필터를 끝까지 따라간 수가 같다`() {
        val recipientId = requireNotNull(fixtures.user("수신자").id)
        val ids = (1..7).map { requireNotNull(fixtures.invitationNotification(recipientId).id) }
        jdbc.update("update notifications set read_at = now() where id in (?, ?)", ids[1], ids[4])

        val unread = collect { cursor ->
            getNotificationsService(
                recipientId,
                cursor?.first,
                cursor?.second,
                limit = 2,
                filter = NotificationFilter.UNREAD,
                withNewTypes = true,
            )
        }

        assertThat(unread).hasSize(5).doesNotContain(ids[1], ids[4])
        assertThat(getUnreadNotificationCountService(recipientId, withNewTypes = true)).isEqualTo(5)
    }

    @Test
    fun `처리 필요 필터는 대기 중이고 만료되지 않은 초대만 내고 뒤쪽 쪽에서 빠지는 항목이 없다`() {
        val recipientId = requireNotNull(fixtures.user("수신자").id)
        val ids = (1..6).map { requireNotNull(fixtures.invitationNotification(recipientId).id) }
        val resource = { id: String -> requireNotNull(notificationRepository.findById(id)).resourceId }
        jdbc.update("update workspace_invitations set status = 'ACCEPTED' where id = ?", resource(ids[0]))
        jdbc.update("update workspace_invitations set status = 'DECLINED' where id = ?", resource(ids[3]))
        jdbc.update(
            "update workspace_invitations set expires_at = ? where id = ?",
            Timestamp.from(Instant.parse("2020-01-01T00:00:00Z")),
            resource(ids[5]),
        )

        val actionRequired = collect { cursor ->
            getNotificationsService(
                recipientId,
                cursor?.first,
                cursor?.second,
                limit = 1,
                filter = NotificationFilter.ACTION_REQUIRED,
                withNewTypes = true,
            )
        }

        assertThat(actionRequired).containsExactlyInAnyOrder(ids[1], ids[2], ids[4])
    }

    @Test
    fun `모두 읽음은 기준 시각까지만 바꾸고 두 번 불러도 상태가 같다`() {
        val recipientId = requireNotNull(fixtures.user("수신자").id)
        val before = requireNotNull(fixtures.invitationNotification(recipientId).id)
        val upTo = getNotificationsService(recipientId).serverTime
        val after = requireNotNull(fixtures.invitationNotification(recipientId).id)
        // 목록을 본 뒤 도착한 알림 — 기준 시각보다 뒤에 만들어졌다
        jdbc.update("update notifications set created_at = ? where id = ?", Timestamp.from(upTo.plusSeconds(1)), after)

        val (first, second) = LogCapture(MarkAllNotificationsReadService::class).use { logs ->
            val counts =
                markAllNotificationsReadService(recipientId, upTo) to markAllNotificationsReadService(recipientId, upTo)
            // 바뀐 것이 있는 호출만 커밋 뒤 한 줄 남긴다
            assertThat(logs.lines("알림 모두 읽음 완료")).containsExactly("알림 모두 읽음 완료: userId=$recipientId, count=1")
            counts
        }

        assertThat(first).isEqualTo(1)
        assertThat(second).isZero()
        assertThat(requireNotNull(notificationRepository.findById(before)).readAt).isNotNull()
        assertThat(requireNotNull(notificationRepository.findById(after)).readAt).isNull()
        assertThat(getUnreadNotificationCountService(recipientId)).isEqualTo(1)
    }

    /** 커서를 따라 끝까지 모은 알림 id. */
    private fun collect(page: (Pair<Instant, String>?) -> NotificationsResult): List<String> {
        val ids = mutableListOf<String>()
        var cursor: Pair<Instant, String>? = null
        do {
            val result = page(cursor)
            ids += result.items.map { it.notificationId }
            cursor = result.nextCreatedAt?.let { it to requireNotNull(result.nextNotificationId) }
        } while (result.hasMore)
        return ids
    }
}
