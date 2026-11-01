package com.heymoa.diarization.application

import com.heymoa.shared.infra.DiarizationProperties
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class RecoverStaleDiarizationJobsServiceTest :
    DescribeSpec({
        val now = Instant.parse("2026-11-01T00:00:00Z")

        describe("화자 분리 기능이 꺼져 있어도") {
            it("시한을 넘긴 미제출 잡은 실패로 마감하고 업체 조회는 하지 않는다") {
                val jobs = mockk<DiarizationJobRepository> {
                    every { findUnsubmittedCreatedBeforeIds(now.minus(Duration.ofHours(24)), any()) } returns
                        listOf("0HZJOB0000001")
                }
                val state =
                    mockk<DiarizationJobStateHandler> { every { failUnsubmitted("0HZJOB0000001") } returns true }
                val properties = mockk<DiarizationProperties> {
                    every { pyannote.enabled } returns false
                    every { watchdog.resultTtl } returns Duration.ofHours(24)
                }
                val api = mockk<DiarizationProviderPort>()

                RecoverStaleDiarizationJobsService(
                    jobs,
                    mockk(),
                    state,
                    api,
                    properties,
                    mockk(),
                    Clock.fixed(now, ZoneOffset.UTC),
                )()

                verify(exactly = 1) { state.failUnsubmitted("0HZJOB0000001") }
                verify(exactly = 0) { jobs.findStaleSubmittingIds(any(), any()) }
                verify(exactly = 0) { jobs.findStaleSubmitted(any(), any()) }
            }
        }
    })
