package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutboxEvent
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.infra.DiarizationProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

/**
 * 화자 분리가 끝난 회의의 녹음을 지우라는 의도를 **잡 종결과 같은 트랜잭션에** 쓴다 (APP-1374).
 *
 * 녹음을 읽는 곳은 화자 분리 조립 하나뿐이고 노트당 잡이 하나라(`uk_diarization_jobs_note`), 잡이 결과(성공·실패)를 받는 순간
 * 그 회의의 녹음은 더 쓸 데가 없다. 그래서 웹훅 본문이 아니라 **종결 전이**(`DiarizationJob.awaitReview`)에 묶는다 — 웹훅·폴링 복구·
 * 조립 실패·제출 유실이 모두 그 전이를 지나고, 전이는 잡 행 잠금 아래 `hasResult`·단계로 한 번만 일어난다. 중복 웹훅·재시도는 전이를
 * 다시 일으키지 않으므로 이 행도 다시 안 생긴다.
 *
 * **실패로 끝나도 지운다.** 실패한 잡을 다시 조립하는 길은 없다 — 즉시 삭제는 「재시도하지 않는다」를 뜻한다. 다시 돌리고 싶어지면
 * 그때 이 삭제부터 미뤄야 한다.
 */
@Component
class RecordingPurgeHandler(
    private val outboxEvents: OutboxEventRepository,
    private val properties: DiarizationProperties,
    private val clock: Clock,
    private val metrics: DiarizationMetrics,
) {
    /**
     * 종결 전이 직후 부른다. 행을 둘 쓴다 — 지금 하나, lease 만료 뒤 하나.
     *
     * 두 번째는 lease 를 잃고도 계속 돌던 옛 조립 작업자가 같은 합본 키(`merged/{jobId}.flac`)를 **다시 올리는** 것을 줍는다. 그 작업자는
     * 합본 기록에서 lease 를 잃었음을 알고 제출하지 않지만, 합본을 지우지는 않는다(남이 그 키로 업체에 냈을 수 있다). 노트 삭제와 같은 방식이다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun concluded(job: DiarizationJob) {
        // 종결 전이가 모두 여기를 지납니다. 잡 결과를 세는 자리도 이 한 곳입니다 (APP-1538)
        metrics.concluded(job)
        outboxEvents.save(event(job, Cause.CONCLUDED))
        outboxEvents.save(
            event(job, Cause.CONCLUDED).also {
                it.deferUntil(clock.instant().plus(properties.leaseDuration).plus(LATE_UPLOAD_MARGIN))
            },
        )
    }

    /**
     * 잡이 이미 종결된 회의에 소리가 늦게 봉인됐다(종료 뒤 스트림 꼬리·S3 대조로 되살린 행). 이 소리는 화자 분리에 다시 안 쓰이므로
     * 30일 만료를 기다리지 않고 바로 지운다. 봉인 트랜잭션은 노트를 잠그고 있고, 그 소리는 행이 남기 전에 이미 S3 에 있다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lateAudio(job: DiarizationJob) {
        outboxEvents.save(event(job, Cause.LATE_AUDIO))
    }

    private fun event(job: DiarizationJob, cause: Cause): OutboxEvent {
        val now = clock.instant()
        return OutboxEvent.of(
            eventType = DiarizationOutboxEvent.NOTE_RECORDING_PURGE.name,
            aggregateId = job.noteId,
            payload = mapOf("jobId" to requireNotNull(job.id), "cause" to cause.code, "requestedAt" to now.toString()),
            now = now,
        )
    }

    enum class Cause(val code: String) {
        CONCLUDED("concluded"),
        LATE_AUDIO("late_audio"),
    }

    private companion object {
        /** 노트 삭제의 두 번째 정리와 같은 여유. lease 를 막 넘긴 작업자가 올리기를 마칠 시간이다. */
        val LATE_UPLOAD_MARGIN: Duration = Duration.ofMinutes(5)
    }
}
