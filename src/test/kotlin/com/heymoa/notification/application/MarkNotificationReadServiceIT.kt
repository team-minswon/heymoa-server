package com.heymoa.notification.application

import com.heymoa.notification.application.exception.NotificationNotFoundException
import com.heymoa.notification.domain.Notification
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.InvitationTokenCodec
import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class MarkNotificationReadServiceIT(
    private val markNotificationReadService: MarkNotificationReadService,
    private val getNotificationsService: GetNotificationsService,
    private val notificationRepository: NotificationRepository,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `알림을 읽음 처리하면 read_at이 기록된다`() {
        val f = fixture()
        val notificationId = f.saveNotification(f.saveInvitation(f.inviterId))

        markNotificationReadService(notificationId, f.inviteeId)

        assertThat(requireNotNull(notificationRepository.findById(notificationId)).readAt).isNotNull()
    }

    @Test
    fun `이미 읽은 알림은 read_at을 덮어쓰지 않는다`() {
        val f = fixture()
        val notificationId = f.saveNotification(f.saveInvitation(f.inviterId))
        markNotificationReadService(notificationId, f.inviteeId)
        val firstReadAt = requireNotNull(notificationRepository.findById(notificationId)).readAt

        markNotificationReadService(notificationId, f.inviteeId)

        assertThat(requireNotNull(notificationRepository.findById(notificationId)).readAt).isEqualTo(firstReadAt)
    }

    @Test
    fun `다른 사용자의 알림은 읽음 처리할 수 없다`() {
        val f = fixture()
        val notificationId = f.saveNotification(f.saveInvitation(f.inviterId))

        assertThatThrownBy { markNotificationReadService(notificationId, f.inviterId) }
            .isInstanceOf(NotificationNotFoundException::class.java)
    }

    @Test
    fun `알림 목록은 최신순으로 조회되고 unreadCount를 포함한다`() {
        val f = fixture()
        val firstInvitationId = f.saveInvitation(f.inviterId)
        val firstNotificationId = f.saveNotification(firstInvitationId)
        requireNotNull(workspaceInvitationRepository.findById(firstInvitationId)).also {
            it.decline()
            workspaceInvitationRepository.save(it)
        }
        val secondInviterId = requireNotNull(fixtures.user("둘째초대자").id)
        val secondInvitationId = f.saveInvitation(secondInviterId)
        val secondNotificationId = f.saveNotification(secondInvitationId)
        markNotificationReadService(firstNotificationId, f.inviteeId)

        val result = getNotificationsService(f.inviteeId)

        assertThat(result.items.map { it.notificationId })
            .containsExactly(secondNotificationId, firstNotificationId)
        assertThat(result.unreadCount).isEqualTo(1L)
        val latest = requireNotNull(result.items.first().invitation)
        assertThat(result.items.first().readAt).isNull()
        assertThat(latest.invitationId).isEqualTo(secondInvitationId)
        assertThat(latest.status).isEqualTo(WorkspaceInvitationStatus.PENDING)
        assertThat(latest.role).isEqualTo(WorkspaceMemberRole.MEMBER)
        assertThat(latest.workspaceName).isEqualTo("제품팀")
        assertThat(latest.inviterName).isEqualTo("둘째초대자")
    }

    // 멤버십은 만들지 않는다 — 알림 조회는 초대 행만 본다.
    private fun fixture(): Fixture {
        val workspace = fixtures.workspace("제품팀")
        val inviterId = requireNotNull(fixtures.user("초대자").id)
        val inviteeId = requireNotNull(fixtures.user("피초대자").id)
        return Fixture(workspace, inviterId, inviteeId)
    }

    private inner class Fixture(val workspace: Workspace, val inviterId: String, val inviteeId: String) {
        val workspaceId: String get() = requireNotNull(workspace.id)

        fun saveInvitation(inviterId: String): String = requireNotNull(
            workspaceInvitationRepository.save(
                WorkspaceInvitation.create(
                    workspaceId = workspaceId,
                    inviterUserId = inviterId,
                    inviteeUserId = inviteeId,
                    inviteeEmail = "invitee@heymoa.com",
                    tokenDigest = InvitationTokenCodec().issue().digest,
                    expiresAt = Instant.now().plus(Duration.ofDays(1)),
                    role = WorkspaceMemberRole.MEMBER,
                ),
            ).id,
        )

        fun saveNotification(invitationId: String): String = requireNotNull(
            notificationRepository.save(Notification.workspaceInvitation(inviteeId, invitationId)).id,
        )
    }
}
