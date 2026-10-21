package com.heymoa.notification.application.dto

/**
 * 선택 메일 한 통에 싣는 수신거부 링크(APP-1311). [pageUrl] 은 푸터의 사람용 링크(web 확인 화면), [oneClickUrl] 은 메일 앱이
 * POST 하는 server 주소다. 둘 다 UTM 을 붙이지 않는다.
 */
data class UnsubscribeLinks(val pageUrl: String, val oneClickUrl: String) {
    /** RFC 8058 원클릭 헤더. `mailto:` 는 넣지 않는다. 순서는 `List-Unsubscribe` 가 먼저다. */
    val headers: Map<String, String>
        get() = linkedMapOf(
            "List-Unsubscribe" to "<$oneClickUrl>",
            "List-Unsubscribe-Post" to "List-Unsubscribe=One-Click",
        )
}
