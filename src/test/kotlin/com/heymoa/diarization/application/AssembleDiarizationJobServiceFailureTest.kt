package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.MergePlan
import com.heymoa.diarization.infra.DiarizationProperties
import com.heymoa.diarization.infra.pyannote.PyannoteApi
import com.heymoa.transcription.application.AudioIngestHandler
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.net.SocketTimeoutException
import java.time.Clock

/**
 * 조립이 왜 멈췄는지에 따라 잡의 운명이 갈린다.
 *
 * - **종료(배포)로 끊긴 것은 실패가 아니다.** `AWAITING_REVIEW` 로 굳히면 재시도되지 않고 사람이 손으로 화자를 단다.
 *   lease 를 놓아 다른 태스크가 다시 집게 한다.
 * - **진짜 실패는 확인 대기로 보내되 lease 주인만** 보낸다. 15분을 넘겨 남이 다시 집은 뒤 늦게 실패한 작업자가
 *   새 작업자의 잡을 덮으면 정상 제출이 사라진다.
 */
class AssembleDiarizationJobServiceFailureTest :
    DescribeSpec({
        val claimed = DiarizationJobStateHandler.Claimed("job-1", "note-1", "owner-1")

        fun serviceFailingWith(state: DiarizationJobStateHandler, failure: Throwable): AssembleDiarizationJobService {
            val properties = mockk<DiarizationProperties>(relaxed = true)
            val planFactory = mockk<MergePlanFactory>()
            val encoder = mockk<MergedAudioEncoder>()
            every { properties.pyannote.enabled } returns true
            every { state.claim() } returns claimed
            every { state.exists(any()) } returns true
            every { planFactory.of("note-1") } returns mockk<MergePlan> { every { expectedBytes } returns 320L }
            every { encoder.encode<Unit>(any(), any()) } throws failure
            return AssembleDiarizationJobService(
                state,
                mockk<AudioIngestHandler>(relaxed = true),
                planFactory,
                mockk(relaxed = true),
                mockk(relaxed = true),
                encoder,
                mockk<PyannoteApi>(),
                properties,
                Clock.systemUTC(),
            )
        }

        describe("조립 도중 스레드가 인터럽트되면") {
            it("실패로 확정하지 않고 lease 를 놓아 다시 집히게 한다") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                val service = serviceFailingWith(state, InterruptedException())

                service() shouldBe false

                verify { state.releaseLease("job-1", "owner-1") }
                verify(exactly = 0) { state.finish(any(), any(), any(), any()) }
                // 종료 신호를 삼키면 드레이너가 멈추지 않는다
                Thread.interrupted() shouldBe true
            }

            it("원인 사슬 안의 인터럽트도 같게 본다 (S3·파이프 읽기가 감싸 던진다)") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                val service = serviceFailingWith(state, RuntimeException("읽기 중단", InterruptedException()))

                service() shouldBe false

                verify { state.releaseLease("job-1", "owner-1") }
                verify(exactly = 0) { state.finish(any(), any(), any(), any()) }
                Thread.interrupted() shouldBe true
            }
        }

        describe("소켓 읽기 타임아웃은") {
            // InterruptedIOException 의 하위 클래스라 종료 신호로 오인하기 쉽다. 오인하면 업체가 받은 뒤 응답만
            // 늦은 제출을 lease 를 놓고 다시 제출해 중복 과금한다
            it("종료 신호가 아니라 진짜 실패다") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                val service =
                    serviceFailingWith(state, RuntimeException("읽기 실패", SocketTimeoutException("Read timed out")))

                service() shouldBe true

                verify { state.finish("job-1", DiarizationOutcome.FAILED, "읽기 실패", "owner-1") }
                verify(exactly = 0) { state.releaseLease(any(), any()) }
                Thread.interrupted() shouldBe false
            }
        }

        describe("종료 신호로 끊긴 뒤 lease 를 못 놓아도") {
            it("배포마다 ERROR 를 내지 않고 다음 주기(lease 만료)에 다시 집히도록 둔다") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                every { state.releaseLease(any(), any()) } throws IllegalStateException("커넥션 없음")
                val service = serviceFailingWith(state, InterruptedException())

                service() shouldBe false

                verify(exactly = 0) { state.finish(any(), any(), any(), any()) }
                Thread.interrupted() shouldBe true
            }
        }

        describe("조립이 진짜로 실패하면") {
            it("lease 주인으로서 확인 대기로 보낸다") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                val service = serviceFailingWith(state, IllegalStateException("boom"))

                service() shouldBe true

                verify { state.finish("job-1", DiarizationOutcome.FAILED, "boom", "owner-1") }
                verify(exactly = 0) { state.releaseLease(any(), any()) }
            }
        }
    })
