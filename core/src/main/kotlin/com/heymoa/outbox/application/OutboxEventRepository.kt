package com.heymoa.outbox.application

import com.heymoa.outbox.domain.OutboxEvent
import java.time.Instant

interface OutboxEventRepository {
    /**
     * id 가 없으면 새 행이라 저장하고 [OutboxEventSaved] 로 알린다. id 가 있으면 [claimPending] 으로 집은 행의 발행·실패 표시를
     * 반영한다(알리지 않는다). 모델은 영속 컨텍스트에 붙어 있지 않아 **바꾼 뒤에는 이 메서드를 불러야 DB 에 간다.**
     * 반환값이 id(일련 번호)와 감사 시각이 채워진 모델이다.
     */
    fun save(event: OutboxEvent): OutboxEvent

    /**
     * 보낼 차례가 된 것을 집는다. **부르는 쪽이 트랜잭션을 열어야** 잠금이 유지된다.
     *
     * `PENDING` 이면서 [now] 가 `nextAttemptAt` 을 지난 것만이다 -- 격리된 것과 백오프
     * 중인 것은 안 걸린다.
     */
    fun claimPending(now: Instant, limit: Int): List<OutboxEvent>

    /**
     * 행 하나를 집는다. [claimPending] 과 같은 조건이라 **미룬 행과 이미 나간 행, 남이 쥔 행은
     * `null`** 이다. 부르는 쪽이 트랜잭션을 열어야 잠금이 유지된다.
     */
    fun claimPendingById(id: Long, now: Instant): OutboxEvent?

    /**
     * 나갔어야 하는데 아직 안 나간(`PENDING`) 행 중 가장 오래 밀린 것이 **언제부터 밀렸나**. 없으면 null.
     *
     * - 한 번도 시도하지 않은 행은 나갈 시각(`nextAttemptAt`)이 지난 것만 세고, 그 시각부터 잰다. 일부러 미뤄 쓴 행(lease 만료 뒤의
     *   두 번째 정리 등)은 그 시각이 올 때까지 밀린 것이 아니다 -- 생성 시각으로 재면 회의가 끝날 때마다 20분짜리 정체가 찍힌다.
     * - 한 번이라도 실패한 행은 백오프 중이어도 세고, 생성 시각부터 잰다 -- 안 나간 것은 안 나간 것이다.
     */
    fun findOldestOverdueSince(now: Instant): Instant?

    fun countFailedByEventType(): Map<String, Long>
}
