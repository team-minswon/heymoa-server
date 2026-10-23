package com.heymoa.shared.infra

import com.heymoa.shared.domain.MailKind
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

/**
 * 메일 종류별 발송 성공·실패. 수신자 한 명이 한 번입니다. 레지스트리 선택은 [OutboxMetrics] 와 같습니다.
 *
 * `sent` 는 **SES 가 요청을 접수했다**는 뜻이지 도착이 아닙니다. 억제 목록에 걸려 버려진 메일도 `sent` 입니다.
 * 전달·반송·컴플레인은 SES 구성 세트 이벤트(CloudWatch `AWS/SES`)가 말합니다 — deploy/app/README.md 「SES 전달 신호」(APP-1305).
 */
@Component
class MailMetrics {
    private val registry = Metrics.globalRegistry

    init {
        // 첫 실패에서 계열이 태어나면 increase() 가 그 실패를 못 셉니다 (APP-755)
        MailKind.entries.forEach { kind -> listOf(SENT, FAILED).forEach { counter(kind, it).increment(0.0) } }
    }

    fun sent(kind: MailKind) = counter(kind, SENT).increment()

    fun failed(kind: MailKind) = counter(kind, FAILED).increment()

    private fun counter(kind: MailKind, outcome: String) =
        registry.counter("mail.send", "kind", kind.name, "outcome", outcome)

    private companion object {
        const val SENT = "sent"
        const val FAILED = "failed"
    }
}
