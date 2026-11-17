package com.heymoa.diarization.application

import com.heymoa.diarization.application.event.DiarizationFailedEvent
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.infra.DiarizationProperties
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * 잡의 상태 전이만 맡는다 (APP-419).
 *
 * **조립 유스케이스에서 갈라 놓은 이유가 트랜잭션이다.** 같은 클래스 안에서 부르면
 * `@Transactional` 이 프록시를 안 지나 **아무 트랜잭션도 안 열린다.** 그리고 조립은
 * 몇 분짜리라 그 전체를 한 트랜잭션으로 묶으면 커넥션 풀이 마른다 — 상태를 쓰는
 * 짧은 트랜잭션만 여기서 열고, 외부 작업은 락 밖에서 돈다.
 *
 * **종결 전이(확인 대기로 보내기)마다 같은 트랜잭션에 녹음 삭제 의도를 쓴다**([RecordingPurgeHandler], APP-1374). 여기 셋(마감·
 * 인터럽트 실패·제출 유실)과 [ReceiveDiarizationResultHandler] 가 종결 전이의 전부다. 새 종결 자리를 더하면 거기도 부른다.
 */
@Component
class DiarizationJobStateHandler(
    private val jobRepository: DiarizationJobRepository,
    private val properties: DiarizationProperties,
    private val clock: Clock,
    private val productEvent: RecordNoteProductEventHandler,
    private val events: ApplicationEventPublisher,
    private val recordingPurge: RecordingPurgeHandler,
    private val metrics: DiarizationMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 집을 수 있는 잡 하나를 집는다. **`SKIP LOCKED` 라 두 인스턴스가 같은 잡을 안 집는다.**
     */
    @Transactional
    fun claim(): Claimed? {
        val owner = "$OWNER_PREFIX${UUID.randomUUID()}"
        val now = clock.instant()
        val job = jobRepository.claimNext(owner, now, now.plus(properties.leaseDuration)) ?: return null
        metrics.claimed(job, now)
        log.info("화자 분리 잡 점유 완료: jobId={}, noteId={}, owner={}", job.id, job.noteId, owner)
        return Claimed(requireNotNull(job.id), job.noteId, owner, job.participantCount)
    }

    /**
     * 잡을 **끝내지 않고** lease 만 놓는다. 다음 주기에 누구든 다시 집는다.
     *
     * 차단기가 제출을 막았을 때 쓰는 자리다. lease 를 안 놓으면 회로가 30초 뒤 `HALF_OPEN` 이
     * 되어도 이 잡은 **lease 가 만료될 때까지**(기본 15분) 아무도 못 집는다 — 스케줄러가
     * 1분마다 도는데도 그렇다.
     *
     * `owner` 를 받는 이유와 단계를 되돌리는 이유는 [DiarizationJob.requeue] 에 있다.
     */
    @Transactional
    fun requeue(jobId: String, owner: String) {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return
        if (job.requeue(owner)) {
            jobRepository.save(job)
        } else {
            log.warn("화자 분리 잡 리스 반납 건너뜀: jobId={}, owner={}, reason=other_owner", jobId, owner)
        }
    }

    /**
     * 종료 인터럽트로 끊긴 조립을 잡의 잠금 아래에서 가른다. 제출 전이면 lease 를 놓고, 제출이 시작됐으면 실패로
     * 마감한다. 판정은 [DiarizationJob.interrupt] 에 있다.
     *
     * @return 잡이 사라졌으면 `null`
     */
    @Transactional
    fun settleInterruptedAssembly(jobId: String, owner: String, reason: String): DiarizationJob.Interruption? {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return null
        val result = job.interrupt(owner, reason)
        if (result != DiarizationJob.Interruption.NOT_OWNER) jobRepository.save(job)
        if (result == DiarizationJob.Interruption.FAILED) {
            recordingPurge.concluded(job)
            events.publishEvent(DiarizationFailedEvent(job.noteId))
        }
        return result
    }

    /**
     * 합본이 S3 에 올라갔다. **여기서 죽으면 조립만 다시 한다** — 입력이 불변이라 같은 결과다.
     *
     * @return `false` 면 조립이 lease 를 넘겨 **남이 이미 다시 집었다.** 제출하면 두 번 낸다.
     */
    @Transactional
    fun recordMerged(jobId: String, owner: String, key: String, samples: Long): Boolean =
        jobRepository.recordMerged(jobId, owner, key, samples, clock.instant())

    /** 노트가 지워지면 잡도 CASCADE 로 사라진다. 조립 도중 그것을 알아챌 자리다. */
    fun isDeletedWithNote(jobId: String): Boolean = jobRepository.findById(jobId) == null

    /**
     * 업체에 내기 직전, 잡 행을 잠그고 [com.heymoa.diarization.domain.DiarizationStage.SUBMITTING] 으로 옮긴다 (APP-1390).
     *
     * **노트 삭제와 직렬화되는 자리다.** 삭제는 CASCADE 로 이 행을 지우려면 이 잠금을 기다린다. 그래서 여기서 [SubmitStart.STARTED]
     * 를 받으면 「제출 시작 뒤 삭제」(이미 낸 회의를 지운 것과 같다)이고, 삭제가 먼저 커밋됐으면 [SubmitStart.NOTE_DELETED] 라 내보내지
     * 않는다. 업체 호출은 이 트랜잭션 밖이다 — 몇 초짜리 외부 호출 동안 행을 쥐면 삭제가 그만큼 막힌다.
     */
    @Transactional
    fun beginSubmit(jobId: String, owner: String): SubmitStart {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return SubmitStart.NOTE_DELETED
        if (!job.beginSubmit(owner)) return SubmitStart.LEASE_LOST
        jobRepository.save(job)
        return SubmitStart.STARTED
    }

    enum class SubmitStart { STARTED, NOTE_DELETED, LEASE_LOST }

    /**
     * 제출 중인 채 lease 가 만료된 잡을 실패로 마감한다. 작업자가 업체 호출 도중 죽었다(배포 SIGKILL·장애) — 업체가 받았는지 모르므로
     * 다시 내지 않는다(APP-757 과 같은 판정). 잡의 잠금 아래 다시 확인한다 — 그 사이 늦게 돌아온 작업자가 제출을 기록했을 수 있다.
     *
     * @return 마감했으면 `true`
     */
    @Transactional
    fun failStaleSubmitting(jobId: String, now: Instant): Boolean {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return false
        val expiresAt = job.leaseExpiresAt
        if (job.stage != DiarizationStage.SUBMITTING || expiresAt == null || !expiresAt.isBefore(now)) return false
        concludeFailed(job, STALE_SUBMITTING_REASON, failureCode = "submit_lost")
        return true
    }

    /**
     * 업체에 내지 못한 채(조립 대기·조립 중) 전체 시한을 넘긴 잡을 실패로 마감한다. 차단기가 계속 열려 있거나, 조립 중 매번
     * 프로세스가 죽거나, 잡을 만든 뒤 기능을 껐으면 이 잡은 아무도 끝내지 않고 회의 확정이 화자 분리를 무기한 기다린다.
     *
     * 잡의 잠금 아래 단계를 다시 본다. 그 사이 조립 작업자가 제출을 시작했으면(SUBMITTING) 업체가 받았을 수 있어 건드리지 않는다.
     * 조립 중인 작업자의 lease 는 마감이 지운다 — 그 작업자의 합본 기록·제출 시작은 주인·단계 조건에 걸려 아무것도 쓰지 않는다
     * ([recordMerged]·[beginSubmit]).
     *
     * @return 마감했으면 `true`
     */
    @Transactional
    fun failUnsubmitted(jobId: String): Boolean {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return false
        if (job.stage != DiarizationStage.READY && job.stage != DiarizationStage.ASSEMBLING) return false
        concludeFailed(job, UNSUBMITTED_EXPIRED_REASON, failureCode = "assembly_expired")
        return true
    }

    /** 잠근 잡을 실패로 확인 대기에 보낸다. 녹음 삭제 의도·실패 이벤트·제품 사건을 같은 트랜잭션에서 남긴다. */
    private fun concludeFailed(job: DiarizationJob, reason: String?, failureCode: String) {
        job.conclude(DiarizationOutcome.FAILED, reason)
        jobRepository.save(job)
        recordingPurge.concluded(job)
        events.publishEvent(DiarizationFailedEvent(job.noteId))
        productEvent(ProductEventName.DIARIZATION_FAILED, job.noteId, properties = mapOf("reason" to failureCode))
    }

    /**
     * 업체가 받았다. **가장 급한 쓰기다** — 이 전에 죽으면 잡이 도는데 우리가 모르고,
     * 재개하면 다시 제출해서 **중복 과금**이 난다.
     *
     * @return `false` 면 남이 먼저 제출했거나 lease 를 가져갔다. 이번 제출의 결과는 못 받는다.
     */
    @Transactional
    fun recordSubmitted(jobId: String, owner: String, providerJobId: String): Boolean =
        jobRepository.recordSubmitted(jobId, owner, providerJobId, clock.instant())

    /**
     * 사람이 이름을 달 차례로 보낸다. **실패해도 여기로 온다** — 안 그러면 회의가 영영 멈춘다.
     *
     * @param owner 조립 작업자가 부를 때 준다. **lease 를 잃은 작업자의 늦은 결말이 남이 다시 집은 잡을
     *   덮지 못하게** 현재 주인과 다르면 아무것도 안 한다. 수신·복구처럼 lease 밖에서 부르는 자리는 안 준다.
     * @param failureCode 실패로 끝낼 때 제품 사건에 싣는 사유 코드. [reason] 은 한국어 자유문이라 바깥으로 보내지 않는다(APP-1071)
     */
    @Transactional
    fun finish(
        jobId: String,
        outcome: DiarizationOutcome,
        reason: String? = null,
        owner: String? = null,
        failureCode: String = "assembly_failed",
    ) {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return
        if (owner != null && job.leaseOwner != owner) {
            log.warn("화자 분리 잡 마감 건너뜀: jobId={}, owner={}, reason=lease_lost", jobId, owner)
            return
        }
        // 수신 성공과 같은 잠금 아래 재확인합니다. 늦은 실패로 처리 출처를 지우지 않습니다.
        if (job.isConcluded()) return
        if (outcome == DiarizationOutcome.FAILED) {
            concludeFailed(job, reason, failureCode)
            return
        }
        // 성공 마감은 소리가 없어 화자 분리를 건너뛴 회의다. 분리한 것이 아니라 세지 않는다
        job.conclude(outcome, reason)
        jobRepository.save(job)
        recordingPurge.concluded(job)
    }

    private companion object {
        const val OWNER_PREFIX = "assembler-"
        const val STALE_SUBMITTING_REASON = "업체 제출 도중 작업자가 끊겨 접수 여부를 모릅니다"
        const val UNSUBMITTED_EXPIRED_REASON = "업체에 내지 못한 채 화자 분리 시한(24시간)을 넘겼습니다."
    }

    data class Claimed(val jobId: String, val noteId: String, val owner: String, val participantCount: Int? = null)
}
