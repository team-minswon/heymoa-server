package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration
import java.time.Instant

/**
 * [autoRequest] 는 화자 분리 완료·회의 종료 뒤 회의 분석을 스스로 요청할지입니다. 테스트 프로필만 끕니다.
 * [twoPhase] 는 판 2 두 단계 요청(요청 A 즉시 · 요청 B 화자 분리 뒤)을 쓸지입니다. 꺼져 있으면 지금처럼 화자 분리를 기다린 요청
 * 하나입니다. heymoa-ai 가 판 2 를 처리하게 된 뒤에 켭니다.
 * [relationsRetryAttempts] 는 판 2 요청 A 의 프로젝트 대비만 실패했을 때 RELATIONS 만 다시 요청하는 노트당 횟수입니다(0 이면 안 합니다).
 * [requestTimeout] 은 분석 요청 뒤 콜백을 기다리는 상한이고, 넘으면 흐름 상태가 분석 실패입니다. 큐 대기가 들어 있습니다.
 * [projectSummaryTimeout] 은 프로젝트 개념 요약이 같은 상한으로 시작하는 별도 키이고, 넘으면 읽을 때 실패로 보인다. 큐 대기가 들어 있다.
 * [captureRetryAttempts] 는 같은 프로젝트의 요약 접수가 락 경합으로 거부될 때 최초 시도를 포함해 시도하는 횟수의 상한이고,
 * [captureRetryBackoff] 는 시도 사이에 쉬는 시간의 상한이다(실제로는 그 절반에서 상한 사이를 무작위로 쉰다).
 * [summaryRedispatchRounds] 는 접수가 경합으로 소진되거나 접수 큐가 거부했을 때 [summaryRedispatchDelay] 간격으로 요약을 다시
 * 요청하는 횟수의 상한이다(0 이면 다시 요청하지 않는다). 개념 요약 생성을 멈춰 지금은 읽는 곳이 없고 server ② 에서 지운다.
 */
@ConfigurationProperties(prefix = "analysis")
data class AnalysisProperties(
    val ai: AiProperties,
    val autoRequest: Boolean = true,
    val twoPhase: Boolean = false,
    val relationsRetryAttempts: Int = 2,
    val requestTimeout: Duration = Duration.ofMinutes(12),
    val projectSummaryTimeout: Duration = Duration.ofMinutes(12),
    val captureRetryAttempts: Int = 3,
    val captureRetryBackoff: Duration = Duration.ofMillis(40),
    val summaryRedispatchDelay: Duration = Duration.ofSeconds(2),
    val summaryRedispatchRounds: Int = 3,
    val priorNotes: Int = 0,
    val priorEvidenceLines: Int = 3,
    val meetingLinkNotes: Int = 30,
) {
    init {
        require(captureRetryAttempts >= 1) { "captureRetryAttempts 는 1 이상이어야 합니다." }
        require(summaryRedispatchRounds >= 0) { "summaryRedispatchRounds 는 0 이상이어야 합니다." }
        require(relationsRetryAttempts >= 0) { "relationsRetryAttempts 는 0 이상이어야 합니다." }
        require(priorNotes >= 0) { "priorNotes 는 0 이상이어야 합니다." }
        require(priorEvidenceLines >= 0) { "priorEvidenceLines 는 0 이상이어야 합니다." }
        require(meetingLinkNotes >= 0) { "meetingLinkNotes 는 0 이상이어야 합니다." }
    }

    fun projectSummaryExpired(requestedAt: Instant, now: Instant): Boolean =
        requestedAt.plus(projectSummaryTimeout).isBefore(now)

    data class AiProperties(val baseUrl: URI, val callbackBaseUrl: URI)
}
