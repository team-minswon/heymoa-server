package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.GetNotificationsService
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.application.NotificationRepository
import com.heymoa.notification.domain.Notification
import com.heymoa.notification.domain.NotificationType
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate

/** 알림 저장소 호환 단계(APP-1332). 롤링 중 옛 인스턴스와 모르는 종류의 행이 함께 있어도 읽기·읽음 처리가 깨지지 않는다. */
class NotificationStoreCompatIT(
    private val getNotificationsService: GetNotificationsService,
    private val markNotificationReadService: MarkNotificationReadService,
    private val notificationRepository: NotificationRepository,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `옛 인스턴스가 새 열을 모르고 넣은 초대 알림도 목록에 나온다`() {
        val workspace = fixtures.workspace()
        val inviterId = requireNotNull(fixtures.user("초대자").id)
        val recipientId = requireNotNull(fixtures.user("수신자").id)
        val invitationId = requireNotNull(fixtures.invitation(workspace, inviterId, recipientId).id)
        val notificationId = TestTsid.of("옛 인스턴스 알림")
        // 옛 판의 INSERT 와 같은 열만 쓴다(payload·dedupe_key 를 모른다)
        jdbc.update(
            "insert into notifications (id, user_id, type, resource_id, created_at, updated_at) " +
                "values (?, ?, 'WORKSPACE_INVITATION', ?, now(), now())",
            notificationId,
            recipientId,
            invitationId,
        )

        val result = getNotificationsService(recipientId)

        assertThat(result.items.map { it.notificationId }).containsExactly(notificationId)
        assertThat(result.unreadCount).isEqualTo(1)
    }

    @Test
    fun `모르는 종류의 행이 있어도 목록과 읽음 처리가 실패하지 않는다`() {
        val recipientId = requireNotNull(fixtures.user("수신자").id)
        val invitation = fixtures.invitationNotification(recipientId)
        val unknownId = TestTsid.of("모르는 종류 알림")
        jdbc.update(
            "insert into notifications (id, user_id, type, resource_id, created_at, updated_at) " +
                "values (?, ?, 'SOMETHING_FROM_THE_FUTURE', ?, now(), now())",
            unknownId,
            recipientId,
            TestTsid.of("모르는 원본"),
        )

        val result = getNotificationsService(recipientId)
        markNotificationReadService(unknownId, recipientId)

        assertThat(result.items.map { it.notificationId }).containsExactly(invitation.id)
        assertThat(result.unreadCount).isEqualTo(1)
        val read = requireNotNull(notificationRepository.findById(unknownId))
        assertThat(read.type).isEqualTo("SOMETHING_FROM_THE_FUTURE")
        assertThat(read.readAt).isNotNull()
    }

    @Test
    fun `같은 사용자에게 같은 중복 방지 키의 두 번째 행은 거절된다`() {
        val recipientId = requireNotNull(fixtures.user("수신자").id)
        val other = requireNotNull(fixtures.user("다른 수신자").id)
        val key = "WORKSPACE_INVITATION:${TestTsid.of("초대")}"
        fun withKey(userId: String, dedupeKey: String?) = Notification.create(
            userId,
            NotificationType.WORKSPACE_INVITATION,
            TestTsid.of("초대"),
            payload = mapOf("workspaceName" to "제품팀"),
            dedupeKey = dedupeKey,
        )
        notificationRepository.save(withKey(recipientId, key))
        // 키가 없는 옛 행끼리, 다른 사용자의 같은 키는 충돌하지 않는다
        notificationRepository.save(withKey(recipientId, null))
        notificationRepository.save(withKey(recipientId, null))
        notificationRepository.save(withKey(other, key))

        assertThatThrownBy { notificationRepository.save(withKey(recipientId, key)) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        val count = jdbc.queryForObject(
            "select count(*) from notifications where user_id = ? and dedupe_key = ?",
            Long::class.java,
            recipientId,
            key,
        )
        assertThat(count).isEqualTo(1)
    }
}
