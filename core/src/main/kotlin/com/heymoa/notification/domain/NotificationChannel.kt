package com.heymoa.notification.domain

/** 알림을 받는 길. DB `notification_preferences.channel` 의 CHECK 값과 같다. */
enum class NotificationChannel {
    WEB,
    EMAIL,
}
