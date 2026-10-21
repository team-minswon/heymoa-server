package com.heymoa.note.application

import java.time.LocalDate

/**
 * 사용자당 하루 메일 상한(`user_mail_daily_counters`). 예약은 한 문장의 조건부 UPSERT 라 인스턴스가 둘이어도 상한을 넘지 않는다.
 * 부르는 쪽의 트랜잭션에 참여한다 — 발송이 던져 롤백되면 예약도 돌아간다.
 */
interface MailDailyCapPort {
    /** [day](KST)의 [capGroup] 수를 하나 올린다. 이미 [limit] 이면 올리지 않고 false 다. */
    fun reserve(userId: String, capGroup: String, day: LocalDate, limit: Int): Boolean

    /** 예약을 하나 돌린다. 던지지 않고 마감하는 거절(받는 주소 탓)처럼 보내지 못한 예약에 쓴다. */
    fun release(userId: String, capGroup: String, day: LocalDate)
}
