package com.heymoa.diarization.presentation.scheduler

import com.heymoa.config.documents
import com.heymoa.diarization.application.DiarizationAssemblyDrainer
import com.heymoa.diarization.application.ManualExecutor
import com.heymoa.diarization.application.RecoverStaleDiarizationJobsService
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import org.springframework.boot.convert.DurationStyle
import org.springframework.scheduling.annotation.Scheduled
import java.time.Duration

/** 조립은 회의 종료 뒤 대기를 줄이려 짧게, 복구는 업체 조회라 길게 둔다 (APP-734). */
class DiarizationSchedulerTest :
    DescribeSpec({
        val common = documents().single { it["spring.config.activate.on-profile"] == null }

        fun intervalOf(method: String): Duration {
            val expression = DiarizationScheduler::class.java.getMethod(method)
                .getAnnotation(Scheduled::class.java).fixedDelayString
            val key = expression.removePrefix("\${").removeSuffix("}")
            return DurationStyle.detectAndParse(common.getValue(key).toString())
        }

        describe("화자 분리 스케줄러는") {
            it("조립을 10초 안쪽으로 돈다") {
                intervalOf("run") shouldBeLessThanOrEqualTo Duration.ofSeconds(10)
            }

            it("복구는 1분 주기를 유지한다") {
                intervalOf("recover") shouldBe Duration.ofMinutes(1)
            }

            // 조립을 스케줄러 스레드에서 돌리지 않는다 — 긴 회의는 조립 하나가 30초쯤 걸려
            // 공용 풀의 다른 주기 작업을 붙잡는다 (APP-749).
            it("조립을 직접 하지 않고 조립 실행기를 깨우기만 한다") {
                val executor = ManualExecutor()
                val scheduler = DiarizationScheduler(
                    DiarizationAssemblyDrainer(executor, 2) { false },
                    mockk<RecoverStaleDiarizationJobsService>(),
                )

                scheduler.run()

                executor.pending.size shouldBe 1
            }
        }
    })
