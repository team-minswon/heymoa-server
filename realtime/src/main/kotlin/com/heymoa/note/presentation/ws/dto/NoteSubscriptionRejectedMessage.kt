package com.heymoa.note.presentation.ws.dto

/**
 * `preSend` 가 `null` 을 돌려주면 SUBSCRIBE 가 그냥 사라지므로 거절을 따로 알립니다. ERROR 프레임은 Spring 의
 * `StompSubProtocolHandler` 가 보낸 뒤 세션을 닫아 녹음까지 끊기고, simple broker 에는 receipt 가 없습니다.
 */
data class NoteSubscriptionRejectedMessage(
    val type: String = "subscription.rejected",
    val noteId: String,
    val reason: Reason,
) {
    enum class Reason {
        NOT_MEMBER,

        ALREADY_SUBSCRIBED,

        TOO_MANY_SUBSCRIBERS,

        UNAVAILABLE,
    }

    companion object {
        /** `convertAndSendToUser` 가 받는 형태입니다 — 앞의 `/user` 는 그 API 가 붙입니다. */
        const val DESTINATION = "/queue/note-subscriptions"

        const val DESTINATION_WITH_USER = "/user$DESTINATION"
    }
}
