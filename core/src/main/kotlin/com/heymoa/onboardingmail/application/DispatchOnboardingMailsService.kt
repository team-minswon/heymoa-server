package com.heymoa.onboardingmail.application

import com.heymoa.onboardingmail.domain.OnboardingMailTiming
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 주기 틱 하나(PRO-73). ① [OnboardingMailProperties.since] 이후 가입했는데 예약이 없는 사용자의 행을 만든다(발송 시각은 틱 시각이
 * 아니라 **가입 시각**에서 계산하므로 틱이 늦어도 어긋나지 않고, 기능을 켜기 전에 가입한 사람도 같은 길로 채워진다). ② 켜져 있으면
 * 시각이 지난 행을 한 번에 [OnboardingMailProperties.batchSize] 건까지 차례로 보낸다. 한 건의 실패가 다음 건을 막지 않는다.
 */
@Service
class DispatchOnboardingMailsService(
    private val schedules: OnboardingMailScheduleRepository,
    private val send: SendOnboardingMailHandler,
    private val properties: OnboardingMailProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke() {
        schedule()
        if (!properties.enabled) return
        schedules.dueUserIds(clock.instant(), properties.batchSize).forEach { userId ->
            runCatching { send(userId) }
                .onFailure { log.warn("첫 가입 안내 메일 발송 실패: userId={}, exception={}", userId, it.javaClass.simpleName) }
        }
    }

    private fun schedule() {
        schedules.usersMissingSchedule(properties.since, properties.batchSize).forEach { user ->
            val sendAt = OnboardingMailTiming.sendAt(user.createdAt, properties.delay, properties.sendTime)
            if (schedules.insertIfAbsent(user.userId, sendAt)) {
                log.info("첫 가입 안내 메일 예약: userId={}, sendAt={}", user.userId, sendAt)
            }
        }
    }
}
