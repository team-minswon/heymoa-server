package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.NotificationRepository
import com.heymoa.notification.domain.Notification
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class NotificationRepositoryImpl(private val notificationJpaRepository: NotificationJpaRepository) :
    NotificationRepository {
    override fun save(notification: Notification): Notification = notificationJpaRepository.save(notification)

    override fun findById(id: String): Notification? = notificationJpaRepository.findByIdOrNull(id)

    override fun findByIdForUpdate(id: String): Notification? = notificationJpaRepository.findByIdForUpdate(id)
}
