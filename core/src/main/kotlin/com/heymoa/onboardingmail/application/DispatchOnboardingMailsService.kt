package com.heymoa.onboardingmail.application

import com.heymoa.onboardingmail.application.OnboardingMailScheduleRepository.Status
import com.heymoa.onboardingmail.domain.OnboardingMailOutboxEvent
import com.heymoa.onboardingmail.domain.OnboardingMailTiming
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

@Service
class DispatchOnboardingMailsService(
    private val schedules: OnboardingMailScheduleRepository,
    private val outbox: OutboxEventRepository,
    private val properties: OnboardingMailProperties,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastFailures: Set<String> = emptySet()

    operator fun invoke(): Int {
        val now = clock.instant()
        schedule()
        if (!properties.enabled) return 0
        val failures = mutableSetOf<String>()
        val stale = now.minus(properties.queueRetryDeadline)
        schedules.staleUserIds(Status.QUEUED, stale, properties.intakePerTick)
            .forEach { perRow(it, failures) { expire(it, Status.QUEUED, "delivery_failed") } }
        schedules.staleUserIds(Status.SENDING, stale, properties.intakePerTick)
            .forEach { perRow(it, failures) { expire(it, Status.SENDING, "send_unknown") } }
        var queued = 0
        if (OnboardingMailTiming.inWindow(now, properties.sendTime, properties.sendWindow)) {
            schedules.dueUserIds(now, properties.intakePerTick).forEach { userId ->
                val eventId = perRow(userId, failures) { queue(userId, now) } ?: return@forEach
                queued++
                log.info("첫 가입 안내 메일 접수: userId={}, eventId={}", userId, eventId)
            }
        }
        lastFailures = failures
        return queued
    }

    private fun schedule() {
        schedules.usersMissingSchedule(properties.since, properties.intakePerTick).forEach { user ->
            val sendAt = OnboardingMailTiming.sendAt(user.createdAt, properties.delay, properties.sendTime)
            if (schedules.insertIfAbsent(user.userId, sendAt)) {
                log.info("첫 가입 안내 메일 예약: userId={}, sendAt={}", user.userId, sendAt)
            }
        }
    }

    private fun <T> perRow(userId: String, failures: MutableSet<String>, block: () -> T): T? =
        runCatching { transactionTemplate.execute { block() } }.onFailure {
            val key = "$userId:${it.javaClass.simpleName}"
            failures += key
            if (key !in lastFailures) {
                log.warn("첫 가입 안내 메일 틱 실패: userId={}, exception={}", userId, it.javaClass.simpleName)
            }
        }.getOrNull()

    private fun queue(userId: String, now: Instant): Long? {
        val row = schedules.lock(userId, skipLocked = true) ?: return null
        if (row.status != Status.PENDING) return null
        // DB 정밀도(마이크로초)로 자릅니다. 소비자는 메시지의 표식과 행의 표식이 같을 때만 처리합니다
        val queuedAt = now.truncatedTo(ChronoUnit.MICROS)
        schedules.markQueued(userId, queuedAt)
        val event = outbox.save(
            OutboxEvent.of(
                eventType = OnboardingMailOutboxEvent.FIRST_MEETING_GUIDE_REQUESTED.name,
                aggregateId = userId,
                groupKey = userId,
                payload = mapOf(QUEUED_AT to queuedAt.toString()),
                now = now,
            ),
        )
        return event.id
    }

    private fun expire(userId: String, status: Status, reason: String) {
        val row = schedules.lock(userId, skipLocked = true) ?: return
        if (row.status != status) return
        schedules.close(userId, Status.FAILED, reason)
        log.warn("첫 가입 안내 메일 마감: userId={}, reason={}", userId, reason)
    }

    companion object {
        const val QUEUED_AT = "queuedAt"
    }
}
