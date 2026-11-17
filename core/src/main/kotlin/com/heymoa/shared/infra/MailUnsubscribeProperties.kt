package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

/** [apiBaseUrl] 은 메일 앱의 원클릭 요청(`List-Unsubscribe-Post`)이 바로 닿는 server 주소입니다. web 은 `/v1` 을 프록시하지 않습니다. */
@ConfigurationProperties("email.unsubscribe")
data class MailUnsubscribeProperties(val keyId: Int = 1, val key: String = "", val apiBaseUrl: String)
