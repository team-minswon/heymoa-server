package com.heymoa.notification.application.dto

import com.heymoa.notification.domain.NotificationKind

/** 서명이 맞는 수신거부 토큰의 내용. [kind] 는 링크가 실린 메일의 종류다. 이메일은 담지 않는다. */
data class UnsubscribeToken(val userId: String, val kind: NotificationKind, val version: Int)
