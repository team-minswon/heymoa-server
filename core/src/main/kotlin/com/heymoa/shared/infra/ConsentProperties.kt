package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("consent")
data class ConsentProperties(val privacyVersion: String = "2026-10-23", val termsVersion: String = "2026-10-23")
