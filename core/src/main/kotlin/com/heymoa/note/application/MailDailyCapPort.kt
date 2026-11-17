package com.heymoa.note.application

import java.time.LocalDate

/** 부르는 쪽의 트랜잭션에 참여합니다 — 발송이 던져 롤백되면 예약도 돌아갑니다. */
interface MailDailyCapPort {
    /** [day] 는 KST 날짜입니다. 이미 [limit] 이면 올리지 않고 false 입니다. */
    fun reserve(userId: String, capGroup: String, day: LocalDate, limit: Int): Boolean

    fun release(userId: String, capGroup: String, day: LocalDate)
}
