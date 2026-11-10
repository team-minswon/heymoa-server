package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.support.metrics.MeterCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

private val CREATED_AT = Instant.parse("2026-11-10T00:00:00Z")

/** 저장소가 되살린, 방금 집힌 잡. [updatedAt] 이 생성 시각과 다르면 전에 집혔던 잡이다. */
private fun claimedJob(updatedAt: Instant = CREATED_AT) = DiarizationJob.restore(
    id = "0000000000001",
    noteId = "0000000000002",
    participantCount = null,
    stage = DiarizationStage.ASSEMBLING,
    outcome = null,
    mergedS3Key = null,
    mergedSamples = null,
    mergedResampled = false,
    providerJobId = null,
    submittedAt = null,
    leaseOwner = "assembler-1",
    leaseExpiresAt = CREATED_AT.plusSeconds(900),
    failureReason = null,
    mappedAt = null,
    rawResult = null,
    rawResultOrigin = null,
    rawResultAt = null,
    mappings = { emptyList() },
    createdAt = CREATED_AT,
    updatedAt = updatedAt,
)

class DiarizationMetricsTest :
    DescribeSpec({
        describe("잡 생성부터 집음까지는") {
            it("15초 안이면 SLO 를 지킨 것으로 세고 기다린 시간을 잰다") {
                MeterCapture().use { capture ->
                    DiarizationMetrics().claimed(claimedJob(), CREATED_AT.plusSeconds(15))

                    capture.counter(DiarizationMetrics.JOB_CLAIMED, "slo", "met") shouldBe 1.0
                    capture.counter(DiarizationMetrics.JOB_CLAIMED, "slo", "missed") shouldBe 0.0
                    capture.timerCount(DiarizationMetrics.JOB_CLAIM_WAIT) shouldBe 1L
                    capture.timerTotalMs(DiarizationMetrics.JOB_CLAIM_WAIT) shouldBe 15_000.0
                }
            }

            it("15초를 넘기면 SLO 를 넘긴 것으로 센다") {
                MeterCapture().use { capture ->
                    DiarizationMetrics().claimed(claimedJob(), CREATED_AT.plusSeconds(15).plusMillis(1))

                    capture.counter(DiarizationMetrics.JOB_CLAIMED, "slo", "missed") shouldBe 1.0
                    capture.counter(DiarizationMetrics.JOB_CLAIMED, "slo", "met") shouldBe 0.0
                }
            }

            it("다시 집힌 잡은 세지 않는다") {
                MeterCapture().use { capture ->
                    val reclaimed = claimedJob(updatedAt = CREATED_AT.plusSeconds(60))

                    DiarizationMetrics().claimed(reclaimed, CREATED_AT.plusSeconds(120))

                    capture.counter(DiarizationMetrics.JOB_CLAIMED) shouldBe 0.0
                    capture.timerCount(DiarizationMetrics.JOB_CLAIM_WAIT) shouldBe 0L
                }
            }
        }

        describe("잡 종결은") {
            it("결과 태그로 센다") {
                MeterCapture().use { capture ->
                    val failed = DiarizationJob.create("0000000000002").apply {
                        awaitReview(DiarizationOutcome.FAILED, "업체 실패")
                    }

                    DiarizationMetrics().concluded(failed)

                    capture.counter(DiarizationMetrics.JOB_CONCLUDED, "outcome", "failed") shouldBe 1.0
                    capture.counter(DiarizationMetrics.JOB_CONCLUDED, "outcome", "succeeded") shouldBe 0.0
                }
            }

            it("종결되지 않은 잡은 세지 않는다") {
                MeterCapture().use { capture ->
                    DiarizationMetrics().concluded(DiarizationJob.create("0000000000002"))

                    capture.counter(DiarizationMetrics.JOB_CONCLUDED) shouldBe 0.0
                }
            }
        }

        describe("결과 수신 경로는") {
            it("webhook 과 재조회로 갈라 세고 모르는 값은 other 로 접는다") {
                MeterCapture().use { capture ->
                    val metrics = DiarizationMetrics()

                    metrics.resultReceived(DiarizationJob.ORIGIN_WEBHOOK)
                    metrics.resultReceived(DiarizationJob.ORIGIN_POLL)
                    metrics.resultReceived(DiarizationJob.ORIGIN_POLL)
                    metrics.resultReceived("shadow-rerun")

                    capture.counter(DiarizationMetrics.RESULT_RECEIVED, "origin", "webhook") shouldBe 1.0
                    capture.counter(DiarizationMetrics.RESULT_RECEIVED, "origin", "poll") shouldBe 2.0
                    capture.counter(DiarizationMetrics.RESULT_RECEIVED, "origin", "other") shouldBe 1.0
                }
            }
        }
    })
