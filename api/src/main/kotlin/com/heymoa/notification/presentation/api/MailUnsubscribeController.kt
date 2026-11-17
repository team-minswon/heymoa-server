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

/** POST 는 리다이렉트 없이 이 주소에서 바로 200 을 돌려줍니다. 메일 앱의 원클릭 요청(RFC 8058)은 리다이렉트를 따라가지 않습니다. */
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

    /** 메일 앱은 `List-Unsubscribe=One-Click` 를 폼 본문으로 보냅니다. 확인 화면의 버튼은 본문 없이 부릅니다. */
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
