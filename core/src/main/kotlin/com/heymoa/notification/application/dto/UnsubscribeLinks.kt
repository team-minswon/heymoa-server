package com.heymoa.notification.application.dto

data class UnsubscribeLinks(val pageUrl: String, val oneClickUrl: String) {
    /** RFC 8058 원클릭 헤더입니다. `mailto:` 는 넣지 않고, `List-Unsubscribe` 가 먼저입니다. */
    val headers: Map<String, String>
        get() = linkedMapOf(
            "List-Unsubscribe" to "<$oneClickUrl>",
            "List-Unsubscribe-Post" to "List-Unsubscribe=One-Click",
        )
}
