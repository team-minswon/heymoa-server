package com.heymoa.notification.application.dto

/** 수신거부가 들어온 길. 제품 사건 `email_unsubscribed` 의 `via` 값이다. */
enum class UnsubscribeVia {
    /** 푸터 링크 → web 확인 화면의 버튼 */
    LINK,

    /** 메일 앱의 수신거부 버튼(`List-Unsubscribe=One-Click` 본문의 POST) */
    ONE_CLICK,
    ;

    val wire: String get() = name.lowercase()
}
