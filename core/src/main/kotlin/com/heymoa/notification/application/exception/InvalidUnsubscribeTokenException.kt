package com.heymoa.notification.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 수신거부 링크를 받을 수 없다. 화면에는 한 코드(유효하지 않은 링크)로 나가고, 이유는 로그와 테스트가 가른다.
 * 이유를 응답에 싣지 않는다 — 링크를 가진 사람에게 서명·키 구성을 알려 줄 이유가 없다.
 */
class InvalidUnsubscribeTokenException(val reason: Reason) : BaseException("수신거부 토큰 거절: $reason") {
    enum class Reason {
        /** 모양이 틀렸다(조각 수·base64·숫자) */
        MALFORMED,

        /** 지금 키 번호가 아니다(회전된 이전 키, 없는 키) */
        UNKNOWN_KEY,

        /** 서명이 맞지 않다 */
        BAD_SIGNATURE,

        /** 서명은 맞으나 수신거부 용도의 토큰이 아니다 */
        WRONG_PURPOSE,

        /** 정책 표에 없거나 끌 수 없는 종류 */
        UNKNOWN_KIND,

        /** 사용자별 무효화 번호가 올라가 죽은 링크이거나, 사용자가 없다 */
        REVOKED,
    }
}
