package com.heymoa.shared.infra.posthog

import org.springframework.boot.context.properties.ConfigurationProperties

/** 키가 비면 꺼집니다. 개인정보 처리방침 7조가 이 PostHog 프로젝트(US Cloud)를 전제로 적혀 있어 리전을 바꾸면 [host] 와 7조를 같이 고칩니다. */
@ConfigurationProperties("analytics.posthog")
data class PostHogProperties(val apiKey: String = "", val host: String = "https://us.i.posthog.com") {
    val enabled: Boolean get() = apiKey.isNotBlank()
}
