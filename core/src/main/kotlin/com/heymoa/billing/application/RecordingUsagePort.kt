package com.heymoa.billing.application

import java.time.Instant

/** 새 녹음이 사용량을 잡을 자리. 집행 대상 공간에서만 생긴다. */
data class RecordingUsageTarget(
    val workspaceId: String,
    val usagePeriodId: String,
    val subscriptionId: String,
    val grantId: String,
)

/**
 * 전사가 녹음 사용량을 잡고 정산하는 자리(APP-1562). 전사(높은 층)가 billing(낮은 층)을 부른다. 구현은 [RecordingUsageHandler] 하나다.
 *
 * 집행 대상(`billing.enforced-workspace-ids`)이 아닌 공간은 행을 만들지 않고 녹음 동작이 바뀌지 않는다. 정본은 봉인 때의 `audio_samples` 이고,
 * 정산은 절댓값을 받아 늘어난 만큼만 더하므로 같은 값 재호출·재봉인·낡은 호출이 이중 차감을 만들지 않는다. 봉인 경로의 epoch 검사 뒤에서만 부른다.
 */
interface RecordingUsagePort {
    /**
     * **트랜잭션 밖에서**(노트 잠금 전에) 부른다. 집행 대상이 아니면 null. root·그 달의 FREE 지급·기간 잔고가 없으면 각자 짧은 트랜잭션으로 만든다 —
     * root 생성은 결제 명령과 같은 workspace 잠금을 쓰므로 노트 잠금 아래에서 하면 공간 삭제(workspace → 노트)와 엇갈린다. 기간은 [at] 에 유효한
     * PAID 지급, 없으면 그 달(Asia/Seoul)의 FREE 다.
     */
    fun prepare(workspaceId: String, at: Instant): RecordingUsageTarget?

    /**
     * [target] 이 [at] 에도 같은 지급(유효한 PAID, 없으면 FREE)을 가리키는지. 준비는 노트 잠금 전이라 잠금을 기다리는 사이 PAID 가 끝나거나
     * 회수되거나 달이 바뀔 수 있다 — 새 세션을 만드는 트랜잭션이 노트를 잠근 뒤 확인하고, 아니면 준비부터 다시 한다.
     */
    fun isCurrent(target: RecordingUsageTarget, at: Instant): Boolean

    /** 새 세션을 만드는 트랜잭션 안에서 잔여 안의 예약을 잡는다. 잔여가 0 이면 `RecordingQuotaExceededException` 이다(세션도 롤백된다). */
    fun reserve(sessionId: String, target: RecordingUsageTarget)

    /**
     * 봉인 경로가 같은 트랜잭션에서 부른다. 예약 행이 없는 세션(집행 전 시작·집행 대상 아님)은 건너뛴다. 남은 예약은 세션이 닫혔을 때([closed])만
     * 모두 푼다 — 열린 세션의 봉인(stop 직후 완료 전, 완료가 밀려나 재부착으로 이어 녹음)은 예약을 센 만큼만 줄인다.
     */
    fun settle(sessionId: String, projectId: String, audioSamples: Long, closed: Boolean)

    /** 집행 목록이 비어 있지 않은지. 비면(운영 기본) 사용 기록 행이 생기지 않으니 노트 삭제가 세션·오디오를 읽기 전에 거른다(조회 없음). */
    fun tracksUsage(): Boolean

    /**
     * 이 세션의 사용 기록 행이 있는지. 목록이 비면 조회 없이 false 다. 지금 집행 대상인지는 보지 않는다 — 집행 목록에서 뺀 공간의 남은 예약도
     * [settle] 처럼 정산·해제해야, 같은 달에 다시 집행 대상이 될 때 고아 예약이 한도를 깎지 않는다.
     */
    fun hasUsage(sessionId: String): Boolean

    /** 세션이 닫힐 때 남은 예약을 푼다. 집행 목록이 비면 [settle] 과 같이 사용량 표에 닿지 않는다. 이미 정산했거나 행이 없으면 할 일이 없다. 늦은 봉인이 와도 [settle] 이 실제 길이를 센다. */
    fun release(sessionId: String)
}
