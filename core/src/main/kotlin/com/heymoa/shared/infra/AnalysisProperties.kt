package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration
import java.time.Instant

/**
 * [autoRequest] 는 화자 분리 완료·회의 종료 뒤 회의 분석을 스스로 요청할지입니다. 테스트 프로필만 끕니다.
 * [autoRequestGrace] 는 회의 종료 뒤 자동 요청이 요청 행을 만들 때까지 흐름 상태를 분석 중으로 말하는 시간이다. 자동 요청은
 * 종료 커밋 뒤 별도 executor 에서 만들어져 그 사이 조회는 요청이 없는 것으로 보이는데, 그 틈을 요청 전으로 말하면 화면이
 * 직접 요청 버튼을 내놓는다. 이 시간이 지나도 행이 없으면 자동 요청이 안 만들어진 것이라 요청 전으로 돌아가 직접 요청할 수 있다.
 * [relationsRetryAttempts] 는 판 2 요청 A 의 프로젝트 대비만 실패했을 때 RELATIONS 만 다시 요청하는 노트당 횟수입니다(0 이면 안 합니다).
 * [requestTimeout] 은 분석 요청 뒤 콜백을 기다리는 상한이고, 넘으면 흐름 상태가 분석 실패입니다. 큐 대기가 들어 있습니다.
 * [projectSummaryTimeout] 은 프로젝트 개념 요약이 같은 상한으로 시작하는 별도 키이고, 넘으면 읽을 때 실패로 보인다. 큐 대기가 들어 있다.
 * [captureRetryAttempts] 는 같은 프로젝트의 요약 접수가 락 경합으로 거부될 때 최초 시도를 포함해 시도하는 횟수의 상한이고,
 * [captureRetryBackoff] 는 시도 사이에 쉬는 시간의 상한이다(실제로는 그 절반에서 상한 사이를 무작위로 쉰다).
 */
@ConfigurationProperties(prefix = "analysis")
data class AnalysisProperties(
    val ai: AiProperties,
    val autoRequest: Boolean = true,
    val autoRequestGrace: Duration = Duration.ofSeconds(15),
    val relationsRetryAttempts: Int = 2,
    val requestTimeout: Duration = Duration.ofMinutes(12),
    val runWatchdogFailureAlertAfter: Duration = Duration.ofMinutes(5),
    val projectSummaryTimeout: Duration = Duration.ofMinutes(12),
    val captureRetryAttempts: Int = 3,
    val captureRetryBackoff: Duration = Duration.ofMillis(40),
    val priorNotes: Int = 0,
    val priorEvidenceLines: Int = 3,
    val meetingLinkNotes: Int = 30,
    /** APP-604 AI 배포 뒤에만 켭니다. 수신은 이 설정과 무관하게 새/옛 결과를 모두 받습니다. */
    val finalSummaryInputs: Boolean = false,
) {
    init {
        require(captureRetryAttempts >= 1) { "captureRetryAttempts 는 1 이상이어야 합니다." }
        require(!autoRequestGrace.isNegative) { "autoRequestGrace 는 0 이상이어야 합니다." }
        require(relationsRetryAttempts >= 0) { "relationsRetryAttempts 는 0 이상이어야 합니다." }
        require(!runWatchdogFailureAlertAfter.isNegative && !runWatchdogFailureAlertAfter.isZero) {
            "runWatchdogFailureAlertAfter 는 0보다 커야 합니다."
        }
        require(priorNotes >= 0) { "priorNotes 는 0 이상이어야 합니다." }
        require(priorEvidenceLines >= 0) { "priorEvidenceLines 는 0 이상이어야 합니다." }
        require(meetingLinkNotes >= 0) { "meetingLinkNotes 는 0 이상이어야 합니다." }
    }

    fun projectSummaryExpired(requestedAt: Instant, now: Instant): Boolean =
        requestedAt.plus(projectSummaryTimeout).isBefore(now)

    data class AiProperties(val baseUrl: URI, val callbackBaseUrl: URI)
}
