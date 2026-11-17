package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("app.web")
data class WebProperties(val baseUrl: String)
