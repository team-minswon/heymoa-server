package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 메일 수신거부 링크의 서명 키(APP-1311). 다른 인증 토큰(JWT·OAuth state)과 나눈 키이고, 토큰에 [keyId] 가 실린다.
 *
 * 회전은 [keyId] 를 올리고 [key] 를 바꾸는 것이다. 이전 번호로 서명한 링크는 그 순간부터 거절된다 — 키가 샜을 때 쓰는 수단이라
 * 이전 키를 같이 두지 않는다. [key] 가 비어 있으면 토큰을 발급하지 못하고 모든 링크를 거절한다.
 *
 * [apiBaseUrl] 은 메일 앱의 원클릭 요청(`List-Unsubscribe-Post`)이 바로 닿는 server 주소다. web 은 `/v1` 을 프록시하지 않는다.
 */
@ConfigurationProperties("email.unsubscribe")
data class MailUnsubscribeProperties(val keyId: Int = 1, val key: String = "", val apiBaseUrl: String)
