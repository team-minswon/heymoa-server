package com.heymoa.notification.application.dto

/** 제품 사건 `email_unsubscribed` 의 `via` 값입니다. */
enum class UnsubscribeVia {
    LINK,

    ONE_CLICK,
    ;

    val wire: String get() = name.lowercase()
}
