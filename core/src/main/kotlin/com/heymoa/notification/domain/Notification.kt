package com.heymoa.notification.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "notifications")
class Notification private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val userId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 30, nullable = false, updatable = false)
    val type: NotificationType,
    @Column(length = 13, nullable = false, updatable = false)
    val resourceId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column
    var readAt: Instant? = null
        protected set

    fun markRead(now: Instant) {
        if (readAt == null) {
            readAt = now
        }
    }

    companion object {
        fun workspaceInvitation(recipientUserId: String, invitationId: String): Notification = Notification(
            userId = recipientUserId,
            type = NotificationType.WORKSPACE_INVITATION,
            resourceId = invitationId,
        )
    }
}
