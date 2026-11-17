package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration
import java.time.LocalTime

@ConfigurationProperties("meeting-followup")
data class MeetingFollowupProperties(
    val dryRun: Boolean = true,
    val workspaces: Set<String> = emptySet(),
    val minUtterances: Int = 10,
    val reminderBusinessDays: Int = 1,
    val autoEndBusinessDays: Int = 3,
    val eligibleSinceBusinessDays: Int = 3,
    val sendWindowStart: LocalTime = LocalTime.of(9, 0),
    val sendWindowEnd: LocalTime = LocalTime.of(19, 0),
    val deferredSendTime: LocalTime = LocalTime.of(10, 0),
    val dryRunLookback: Duration = Duration.ofDays(90),
    val flagDefaults: FlagDefaults = FlagDefaults(),
    val intakePerTick: Int = 20,
    val dailyMailCap: Int = 3,
    val autoEndPerTick: Int = 10,
    /** 접수 표식이 이만큼 지나도 소비되지 않은 행을 마감합니다. 큐 가시성 120초 × 3번 수신(그 뒤 DLQ)보다 길어야 합니다. */
    val queueRetryDeadline: Duration = Duration.ofMinutes(15),
    val featureOffRetry: Duration = Duration.ofHours(1),
    val autoEndGrace: Duration = Duration.ofHours(24),
    val autoEndAnalysisAlertAfter: Duration = Duration.ofHours(2),
) {
    init {
        require(minUtterances >= 0 && reminderBusinessDays > 0 && autoEndBusinessDays >= reminderBusinessDays)
        require(eligibleSinceBusinessDays >= 0 && sendWindowStart.isBefore(sendWindowEnd))
        require(intakePerTick > 0 && dailyMailCap > 0 && autoEndPerTick > 0)
    }

    fun allows(workspaceId: String): Boolean = workspaces.isEmpty() || workspaceId in workspaces

    data class FlagDefaults(
        val reminderProduce: Boolean = false,
        val reminderConsume: Boolean = false,
        val autoEndExecute: Boolean = false,
        val analysisReadyProduce: Boolean = false,
    )
}
