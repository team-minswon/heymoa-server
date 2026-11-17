package com.heymoa.shared.infra

import com.heymoa.shared.domain.MailKind
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

/** 메일 종류별 발송 성공·실패입니다. `sent` 는 SES 가 접수했다는 뜻이지 도착이 아닙니다(억제 목록에 걸린 메일도 `sent`). */
@Component
class MailMetrics {
    private val registry = Metrics.globalRegistry

    init {
        // 첫 실패에서 계열이 태어나면 increase() 가 그 실패를 못 셉니다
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
