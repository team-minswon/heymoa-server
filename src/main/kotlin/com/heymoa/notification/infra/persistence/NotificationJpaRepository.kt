package com.heymoa.notification.infra.persistence

import com.heymoa.notification.domain.Notification
import org.springframework.data.jpa.repository.JpaRepository

interface NotificationJpaRepository : JpaRepository<Notification, String>
