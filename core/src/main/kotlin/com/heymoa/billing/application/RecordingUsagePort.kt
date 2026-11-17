package com.heymoa.billing.application

import java.time.Instant

data class RecordingUsageTarget(
    val workspaceId: String,
    val usagePeriodId: String,
    val subscriptionId: String,
    val grantId: String,
)

interface RecordingUsagePort {
    /** 트랜잭션 밖에서(노트 잠금 전에) 부릅니다. 집행 대상이 아니면 null 입니다. */
    fun prepare(workspaceId: String, at: Instant): RecordingUsageTarget?

    fun isCurrent(target: RecordingUsageTarget, at: Instant): Boolean

    fun open(sessionId: String, target: RecordingUsageTarget)

    /** 절댓값을 받아 늘어난 만큼만 더하므로 겹쳐 불러도 한 번만 셉니다. */
    fun settle(sessionId: String, audioSamples: Long)

    fun tracksUsage(): Boolean

    fun usagePeriodIdOf(sessionId: String): String?
}
