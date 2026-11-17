package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "note-result-mail.rate-limit")
data class NoteResultMailRateLimitProperties(val perRequester: Int = 30, val window: Duration = Duration.ofDays(1))
