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

/**
 * 첫 가입 안내 메일 틱 하나(PRO-73). 보내는 것은 큐 소비자([SendOnboardingMailService])다.
 *
 * 1. [OnboardingMailProperties.since] 이후 가입했는데 예약이 없는 사용자의 행을 만든다. 발송 시각은 틱 시각이 아니라 **가입 시각**에서
 *    계산하므로 틱이 늦어도 어긋나지 않는다. 꺼져 있어도 만든다 — 켜기 전에 운영자가 보고 취소할 수 있어야 한다.
 * 2. 켜져 있으면, 접수·시도 표식이 [OnboardingMailProperties.queueRetryDeadline] 보다 오래된 행(큐 재배달을 다 쓰고 DLQ 로 갔거나
 *    소비자가 보내는 중에 죽은 메시지)을 `FAILED` 로 마감한다. 다시 보내지 않는다 — 결과를 모르는 메일을 두 번 보내지 않는다.
 * 3. 발송 창(평일 08:30 부터 3시간) 안이면 시각이 지난 행을 틱당 상한까지 `QUEUED` 로 바꾸고 **같은 트랜잭션에서** 아웃박스에 넣는다.
 *    창 밖이면 다음 평일 아침을 기다린다. 행마다 트랜잭션이라 한 행의 실패가 나머지를 막지 않는다.
 */
@Service
class DispatchOnboardingMailsService(
    private val schedules: OnboardingMailScheduleRepository,
    private val outbox: OutboxEventRepository,
    private val properties: OnboardingMailProperties,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 지난 틱에 실패한 (사용자, 예외). 같은 행이 같은 이유로 계속 실패하면 매 틱 찍지 않는다. */
    @Volatile
    private var lastFailures: Set<String> = emptySet()

    /** 이번 틱에 접수한 메일 수. */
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
                // 커밋이 끝난 뒤에 센다 — 커밋이 실패한 행을 접수 건수에 넣지 않는다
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

    /** 접수했으면 아웃박스 행 id, 아니면 null. */
    private fun queue(userId: String, now: Instant): Long? {
        val row = schedules.lock(userId, skipLocked = true) ?: return null
        if (row.status != Status.PENDING) return null
        // DB 정밀도(마이크로초)로 자른다. 소비자는 메시지의 표식과 행의 표식이 같을 때만 처리한다
        val queuedAt = now.truncatedTo(ChronoUnit.MICROS)
        schedules.markQueued(userId, queuedAt)
        val event = outbox.save(
            OutboxEvent.of(
                eventType = OnboardingMailOutboxEvent.FIRST_MEETING_GUIDE_REQUESTED.name,
                aggregateId = userId,
                groupKey = userId,
                // 식별자와 접수 표식만 싣는다. 수신자·언어는 소비자가 보내기 직전에 다시 읽는다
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
