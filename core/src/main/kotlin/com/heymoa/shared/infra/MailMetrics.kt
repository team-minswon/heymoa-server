package com.heymoa.shared.infra

import com.heymoa.shared.domain.MailKind
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

/** 메일 종류별 발송 성공·실패. 수신자 한 명이 한 번입니다. 레지스트리 선택은 [OutboxMetrics] 와 같습니다. */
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
