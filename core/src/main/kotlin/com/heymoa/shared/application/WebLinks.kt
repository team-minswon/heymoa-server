package com.heymoa.shared.application

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind

/** 메일에 싣는 웹 화면 주소입니다. 웹 라우트가 바뀌면 여기 한 곳을 고칩니다. */
object WebLinks {
    fun note(baseUrl: String, workspaceId: String, noteId: String): String = "$baseUrl/w/$workspaceId/notes/$noteId"

    /** 설정 > 알림 탭으로 보내는 web 리다이렉트 라우트(APP-1341). 로그인 뒤 마지막으로 연 워크스페이스에서 연다. 식별자를 싣지 않는다. */
    fun notificationSettings(baseUrl: String): String = "$baseUrl/settings/notifications"

    /**
     * 설정 > 「내 결제 내역」 탭으로 보내는 web 리다이렉트 라우트(APP-1560). 공간을 떠났거나 관리자에서 내려온 결제자도 열도록 워크스페이스
     * 식별자를 싣지 않는다.
     */
    fun myPayments(baseUrl: String): String = "$baseUrl/settings/payments"

    /** 그 워크스페이스의 설정 > 요금제 탭. 결제 미승인 메일이 다시 결제하러 가는 곳이다(APP-1600) — 요금제 탭은 멤버도 연다. */
    fun workspacePlans(baseUrl: String, workspaceId: String): String = "$baseUrl/w/$workspaceId?settings=billing"

    /** 「내 문의」의 그 항목을 여는 web 리다이렉트 라우트(APP-1399). 로그인 뒤 마지막으로 연 워크스페이스에서 연다. */
    fun inquiry(baseUrl: String, feedbackId: String): String = "$baseUrl/inquiries/$feedbackId"

    fun invite(baseUrl: String, token: String): String = "$baseUrl/invite?token=$token"

    /** 이용약관 제13조(환불). 한국어는 무접두, 그 밖은 언어 접두 경로이고 조 번호 앵커는 web 의 `section-<번호>` 다. */
    fun termsRefund(baseUrl: String, language: Language): String = when (language) {
        Language.KO -> "$baseUrl/terms#section-13"
        Language.EN -> "$baseUrl/en/terms#section-13"
    }

    /**
     * 메일 안의 앱 링크에 고정 UTM 을 붙입니다(APP-1304). 값은 셋 다 고정이라 노트 id·이메일 같은 식별자가 쿼리에 실리지 않습니다.
     *
     * **수신거부·확인 링크에는 부르지 않습니다** — 그 화면은 분석 스크립트 없이 열리고, 유입을 셀 대상이 아닙니다.
     */
    fun fromMail(url: String, kind: MailKind): String {
        val separator = if ('?' in url) '&' else '?'
        return "$url${separator}utm_source=heymoa&utm_medium=email&utm_campaign=${kind.utmCampaign}"
    }
}
