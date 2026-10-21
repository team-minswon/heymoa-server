package com.heymoa.notification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.notification.application.GetMailUnsubscribeService
import com.heymoa.notification.application.UnsubscribeMailService
import com.heymoa.notification.application.dto.UnsubscribeVia
import com.heymoa.notification.presentation.api.dto.MailUnsubscribeResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 메일 수신거부(APP-1311). 로그인·쿠키·CSRF 없이 서명 토큰 `t` 만으로 동작하는 공개 경로다(`SecurityConfig`).
 * GET 은 아무것도 바꾸지 않고, POST 가 끈다. POST 는 리다이렉트 없이 이 주소에서 바로 200 을 돌려준다 — 메일 앱의 원클릭
 * 요청(RFC 8058)은 리다이렉트를 따라가지 않는다. 토큰은 로그·트레이스에 남기지 않는다(`UnsubscribeTokenTraceFilter`).
 */
@RestController
class MailUnsubscribeController(
    private val getMailUnsubscribeService: GetMailUnsubscribeService,
    private val unsubscribeMailService: UnsubscribeMailService,
) {
    @GetMapping(PATH)
    fun getMailUnsubscribe(@RequestParam("t") token: String): ResponseEntity<AppResponse<MailUnsubscribeResponse>> {
        val result = getMailUnsubscribeService(token)
        return ResponseEntity.ok(AppResponse.success(MailUnsubscribeResponse.from(result)))
    }

    /** 메일 앱은 `List-Unsubscribe=One-Click` 를 폼 본문으로 보낸다. 확인 화면의 버튼은 본문 없이 부른다. */
    @PostMapping(PATH)
    fun unsubscribeMail(
        @RequestParam("t") token: String,
        @RequestParam("List-Unsubscribe", required = false) oneClick: String?,
    ): ResponseEntity<AppResponse<MailUnsubscribeResponse>> {
        val via = if (oneClick == ONE_CLICK) UnsubscribeVia.ONE_CLICK else UnsubscribeVia.LINK
        val result = unsubscribeMailService(token, via)
        return ResponseEntity.ok(AppResponse.success(MailUnsubscribeResponse.from(result)))
    }

    companion object {
        const val PATH = "/v1/mail/unsubscribe"
        private const val ONE_CLICK = "One-Click"
    }
}
