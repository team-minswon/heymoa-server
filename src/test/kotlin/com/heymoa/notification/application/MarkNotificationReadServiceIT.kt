package com.heymoa.notification.application

import com.heymoa.notification.application.exception.NotificationNotFoundException
import com.heymoa.notification.domain.Notification
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.InvitationTokenCodec
import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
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
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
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
        val secondInviterId = requireNotNull(saveUser("둘째초대자", "second@heymoa.com", f.workspaceId).id)
        val secondInvitationId = f.saveInvitation(secondInviterId)
        val secondNotificationId = f.saveNotification(secondInvitationId)
        markNotificationReadService(firstNotificationId, f.inviteeId)

        val result = getNotificationsService(f.inviteeId)

        assertThat(result.items.map { it.notificationId })
            .containsExactly(secondNotificationId, firstNotificationId)
        assertThat(result.unreadCount).isEqualTo(1L)
        val latest = result.items.first()
        assertThat(latest.invitationId).isEqualTo(secondInvitationId)
        assertThat(latest.invitationStatus).isEqualTo(WorkspaceInvitationStatus.PENDING)
        assertThat(latest.role).isEqualTo(WorkspaceMemberRole.MEMBER)
        assertThat(latest.workspaceName).isEqualTo("제품팀")
        assertThat(latest.inviterName).isEqualTo("둘째초대자")
        assertThat(latest.readAt).isNull()
    }

    private fun fixture(): Fixture {
        val workspaceId = requireNotNull(workspaceJpaRepository.save(Workspace.create("제품팀")).id)
        val inviterId = requireNotNull(saveUser("초대자", "inviter@heymoa.com", workspaceId).id)
        val inviteeId = requireNotNull(saveUser("피초대자", "invitee@heymoa.com", workspaceId).id)
        return Fixture(workspaceId, inviterId, inviteeId)
    }

    private fun saveUser(name: String, email: String, workspaceId: String): User =
        userJpaRepository.save(User(name = name, email = email, image = null, defaultWorkspaceId = workspaceId))

    private inner class Fixture(val workspaceId: String, val inviterId: String, val inviteeId: String) {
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
