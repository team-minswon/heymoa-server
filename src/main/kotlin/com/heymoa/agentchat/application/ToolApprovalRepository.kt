package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval
import java.time.Instant

interface ToolApprovalRepository {
    /**
     * 같은 id가 없을 때만 등록한다(ON CONFLICT DO NOTHING). 새로 등록했으면 true.
     *
     * "조회로 확인하고 없으면 save"는 동시 도착 시 둘 다 검사를 통과해 PK가 충돌하고, JPA의 INSERT는
     * 커밋 시점에 나가므로 그 예외가 호출부의 runCatching 밖에서 터져 중계 스트림을 끊는다.
     * Postgres는 제약 위반이 나면 트랜잭션 전체를 abort하므로 같은 트랜잭션에서 잡아 복구할 수도 없다
     * — 멱등 판정을 DB에 맡긴다.
     */
    fun insertIfAbsent(approval: ToolApproval): Boolean

    fun findById(id: String): ToolApproval?

    /** PENDING일 때만 EXPIRED로 전이(원자적 조건부 UPDATE). 전이했으면 true. */
    fun expireIfPending(id: String): Boolean

    /** threshold 이전에 생성된 미확정(PENDING·RESOLVING)을 모두 EXPIRED로. 정리한 건수를 돌려준다. */
    fun expireStaleUnresolved(threshold: Instant): Int

    /** PENDING일 때만 RESOLVING으로 전이(원자적 claim). 전이했으면 true — 이 요청만 AI를 호출한다. */
    fun claimForResolution(id: String): Boolean

    /** RESOLVING일 때만 PENDING으로 되돌린다(중계 일시 실패의 재시도 허용). */
    fun releaseClaim(id: String)
}
