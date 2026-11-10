package com.heymoa.auth.application

import java.time.Instant

/**
 * 실시간 소켓(`/ws/transcriptions`) 연결 티켓(APP-1546). 연결 직전에 REST 로 받아 핸드셰이크 주소에 붙인다.
 * 저장하지 않고 일회용 검사도 하지 않는다 — 수명이 짧고, 연결 뒤에는 재검증과 탈퇴 소켓 끊기가 있다.
 */
interface RealtimeTicketPort {
    fun issue(userId: String): RealtimeTicket

    fun verify(ticket: String): Verification

    data class RealtimeTicket(val value: String, val expiresAt: Instant)

    sealed interface Verification {
        data class Valid(val userId: String) : Verification

        /** [reason] 은 로그·지표 태그로만 쓴다: `expired`·`audience`·`signature`·`revoked`·`subject` */
        data class Rejected(val reason: String) : Verification
    }
}
