package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

/** 웹 화면의 기준 주소입니다. 메일 링크가 [com.heymoa.shared.application.WebLinks] 로 이 주소 위에 경로를 붙입니다. */
@ConfigurationProperties("app.web")
data class WebProperties(val baseUrl: String)
