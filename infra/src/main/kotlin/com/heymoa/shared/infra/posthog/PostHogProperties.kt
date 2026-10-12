package com.heymoa.shared.infra.posthog

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 제품 사건을 받는 PostHog 프로젝트 (APP-1071). **키가 비면 꺼진다** — local·랩·시험은 비워 두고 prod 문서만 채운다.
 *
 * 키는 web 이 브라우저에 싣는 공개 프로젝트 키(`phc_…`)라 시크릿이 아니다. 개인정보 처리방침 7조가 이 프로젝트를
 * 전제로 적혀 있다(US Cloud · 보관 1년 · 「Discard client IP data」 켬). 리전을 바꾸면 [host] 와 7조를 같이 고친다.
 */
@ConfigurationProperties("analytics.posthog")
data class PostHogProperties(val apiKey: String = "", val host: String = "https://us.i.posthog.com") {
    val enabled: Boolean get() = apiKey.isNotBlank()
}
