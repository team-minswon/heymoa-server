package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentWriteOperation
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

/**
 * 에이전트 내부 쓰기의 결과 계측입니다. 레지스트리 선택은 [AgentChatMetrics] 와 같습니다.
 *
 * `outcome` 은 저카디널리티만 씁니다 — 성공은 [SUCCESS], 거절·업무 오류는 오류 코드나 예외 이름, 예상 못 한 실패는 [ERROR] 입니다.
 * 가드가 정상 승인을 거절하기 시작하면 거절 코드 비율로 드러납니다.
 */
@Component
class AgentApiMetrics {
    private val registry = Metrics.globalRegistry

    fun writeFinished(operation: AgentWriteOperation, outcome: String) =
        registry.counter("agentapi.write.finished", "operation", operation.name, "outcome", outcome).increment()

    companion object {
        const val SUCCESS = "success"
        const val ERROR = "error"
    }
}
