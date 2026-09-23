package com.heymoa.note.presentation.ws.dto

/**
 * 노트 토픽 구독을 거절했다는 통지.
 *
 * **거절이 무음이었다.** `preSend` 가 `null` 을 돌려주면 그 SUBSCRIBE 프레임은 그냥 사라지고
 * 클라이언트는 성공한 줄 안다. 그 침묵을 메우려고 화면에 30초 안전 폴링이 셋 깔렸다.
 *
 * **ERROR 프레임을 쓸 수 없다.** Spring 의 `StompSubProtocolHandler` 가 ERROR 를 쓴 뒤
 * `finally { session.close(PROTOCOL_ERROR) }` 한다 — 노트 구독 하나가 거절되면 그 탭의
 * **녹음까지 끊긴다.** receipt 도 답이 아니다(simple broker 에 개념이 없다).
 *
 * 그래서 사용자 전용 queue 로 따로 보낸다. 거절당한 구독은 서버에 등록되지 않았으므로
 * 그 destination 으로는 아무것도 못 보낸다. 동일 사용자의 다른 탭으로 퍼지지 않게
 * 거절된 STOMP 세션으로만 전송한다.
 */
data class NoteSubscriptionRejectedMessage(
    val type: String = "subscription.rejected",
    val noteId: String,
    val reason: Reason,
) {
    enum class Reason {
        /** 이 노트를 볼 권한이 없다. 화면은 목록으로 돌려보내야 한다. */
        NOT_MEMBER,

        /** 같은 노트를 이 연결에서 이미 구독하고 있다. 화면의 버그이지 사용자의 문제가 아니다. */
        ALREADY_SUBSCRIBED,

        /** 이 노트의 동시 구독자 상한에 닿았다. 잠시 뒤 다시 시도할 수 있다. */
        TOO_MANY_SUBSCRIBERS,
    }

    companion object {
        /** `convertAndSendToUser` 가 받는 형태 — 앞의 `/user` 는 그 API 가 붙인다. */
        const val DESTINATION = "/queue/note-subscriptions"

        /** 브라우저가 실제로 구독하는 경로. 계약에 적히는 것도 이쪽이다. */
        const val DESTINATION_WITH_USER = "/user$DESTINATION"
    }
}
