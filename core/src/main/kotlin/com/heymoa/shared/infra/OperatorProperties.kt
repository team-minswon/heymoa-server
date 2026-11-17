package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("operator")
data class OperatorProperties(val emails: Collection<String> = listOf("team.minswon@gmail.com"))
