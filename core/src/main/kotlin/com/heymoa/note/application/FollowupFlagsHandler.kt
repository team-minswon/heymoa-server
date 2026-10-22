package com.heymoa.note.application

import com.heymoa.note.application.dto.FollowupFlags
import com.heymoa.note.domain.BusinessDays
import com.heymoa.shared.application.MeetingAutoEndSwitch
import com.heymoa.shared.infra.MeetingFollowupProperties
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * DB 운영 플래그를 실행 직전에 읽는다. 재시작 없이 바뀌어야 하므로 캐시하지 않는다 — 표가 작아 기본 키 몇 줄이다.
 * 리마인더 소비(I17)·자동 종료 실행(I18)도 같은 것을 읽는다.
 */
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

    /**
     * 처음 실제로 켤 때 `eligible_since` 를 [now] 의 몇 영업일 전으로 한 번 써 넣고, 이미 있으면 그 값을 돌려준다.
     * 단계를 올리거나 껐다 켜도 다시 정하지 않는다 — 다시 정하면 그 사이의 정당한 중지분이 「오래됨」으로 빠진다.
     */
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
