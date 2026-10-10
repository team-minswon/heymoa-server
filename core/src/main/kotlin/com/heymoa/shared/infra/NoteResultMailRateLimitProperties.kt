package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 회의 결과 메일의 요청자당 발송 상한. 한 번 발송이 1회이고 수신자 수는 세지 않습니다. 에이전트가 한 사람의 이름으로
 * 사람들에게 메일을 보내는 길이라 모델이 반복 호출해도 하루 총량이 막힙니다.
 */
@ConfigurationProperties(prefix = "note-result-mail.rate-limit")
data class NoteResultMailRateLimitProperties(val perRequester: Int = 30, val window: Duration = Duration.ofDays(1))
