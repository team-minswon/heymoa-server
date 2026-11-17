package com.heymoa.note.application

import com.heymoa.note.application.dto.FollowupFlags
import com.heymoa.note.domain.BusinessDays
import com.heymoa.shared.application.MeetingAutoEndSwitch
import com.heymoa.shared.infra.MeetingFollowupProperties
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class FollowupFlagsHandler(
    private val repository: PausedMeetingFollowupRepository,
    private val properties: MeetingFollowupProperties,
) : MeetingAutoEndSwitch {
    fun read(): FollowupFlags {
        val rows = repository.findFlags()
        val defaults = properties.flagDefaults
        return FollowupFlags(
            reminderProduce = rows[REMINDER_PRODUCE]?.first ?: defaults.reminderProduce,
            reminderConsume = rows[REMINDER_CONSUME]?.first ?: defaults.reminderConsume,
            autoEndExecute = rows[AUTO_END_EXECUTE]?.first ?: defaults.autoEndExecute,
            eligibleSince = rows[ELIGIBLE_SINCE]?.second,
            analysisReadyProduce = rows[ANALYSIS_READY_PRODUCE]?.first ?: defaults.analysisReadyProduce,
        )
    }

    override fun isActive(): Boolean = read().autoEndExecute && !properties.dryRun

    fun fixEligibleSince(now: Instant): Instant {
        repository.insertEligibleSinceIfAbsent(BusinessDays.plus(now, -properties.eligibleSinceBusinessDays), now)
        return checkNotNull(repository.findFlags()[ELIGIBLE_SINCE]?.second) { "eligible_since 를 쓰고 읽지 못했습니다." }
    }

    companion object {
        const val REMINDER_PRODUCE = "reminder_produce"
        const val REMINDER_CONSUME = "reminder_consume"
        const val AUTO_END_EXECUTE = "auto_end_execute"
        const val ELIGIBLE_SINCE = "eligible_since"
        const val ANALYSIS_READY_PRODUCE = "analysis_ready_produce"
    }
}
