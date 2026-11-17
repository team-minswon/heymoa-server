package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.NotificationRepository
import com.heymoa.notification.domain.Notification
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class NotificationRepositoryImplIT(
    private val notificationRepository: NotificationRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `저장하면 식별자와 감사 시각이 반환된 도메인 모델에 채워진다`() {
        val recipientId = requireNotNull(fixtures.user("수신자").id)
        val unsaved = Notification.workspaceInvitation(recipientId, "0HZXEC1MK6P2Q")

        val saved = notificationRepository.save(unsaved)

        assertThat(unsaved.id).isNull()
        assertThat(unsaved.createdAt).isNull()
        assertThat(saved.id).hasSize(13)
        assertThat(saved.createdAt).isAfter(Instant.EPOCH)
        assertThat(saved.updatedAt).isAfter(Instant.EPOCH)
        assertThat(notificationRepository.findById(requireNotNull(saved.id))?.userId).isEqualTo(recipientId)
    }

    @Test
    fun `읽음 처리한 모델은 저장해야 반영된다`() {
        val recipientId = requireNotNull(fixtures.user("수신자").id)
        val saved = notificationRepository.save(Notification.workspaceInvitation(recipientId, "0HZXEC1MK6P2Q"))
        val id = requireNotNull(saved.id)
        val readAt = Instant.parse("2026-10-08T00:00:00Z")
        val loaded = requireNotNull(notificationRepository.findById(id))

        loaded.markRead(readAt)
        assertThat(requireNotNull(notificationRepository.findById(id)).readAt).isNull()

        val updated = notificationRepository.save(loaded)

        assertThat(updated.readAt).isEqualTo(readAt)
        assertThat(updated.createdAt).isCloseTo(saved.createdAt, within(1, ChronoUnit.MICROS))
        assertThat(requireNotNull(notificationRepository.findById(id)).readAt).isEqualTo(readAt)
    }
}
