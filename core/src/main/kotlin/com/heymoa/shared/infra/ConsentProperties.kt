package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 필수 동의 문서의 현재 버전(APP-1276). 내 정보 응답이 「다시 동의해야 하나」를 여기와 동의 기록을 맞대어 판단한다.
 * 문서 본문은 web 에 있으니 web 이 문서를 고쳐 배포할 때 이 값도 같이 올린다 — 올리면 모든 사용자가 다시 동의한다.
 */
@ConfigurationProperties("consent")
data class ConsentProperties(val privacyVersion: String = "2026-10-22", val termsVersion: String = "2026-10-22")
