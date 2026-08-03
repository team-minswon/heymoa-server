package com.heymoa.support.acceptance

import com.heymoa.user.domain.User
import io.restassured.response.ValidatableResponse
import org.springframework.stereotype.Component

/** 알림에 관한 인수 테스트 단계. */
@Component
class NotificationSteps(private val auth: AcceptanceAuth) {
    fun 알림을_조회한다(사용자: User): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/notifications")
        .then()

    fun 읽음으로_표시한다(사용자: User, 알림ID: String): ValidatableResponse = auth.로그인한(사용자)
        .put("/v1/notifications/$알림ID/read")
        .then()
}
