package com.heymoa.diarization.application

import com.heymoa.diarization.domain.MergePlan
import com.heymoa.diarization.infra.pyannote.PyannoteApi
import com.heymoa.shared.infra.DiarizationProperties
import com.heymoa.transcription.application.AudioIngestHandler
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock

/**
 * 밀린 잡이 있는 동안 쉬지 않고 집는 드레이너([DiarizationAssemblyDrainer]) 밑에서는 **「이번엔 미뤘다」를
 * `true` 로 돌려주면 안 된다.** lease 를 놓은 잡을 바로 다시 집어 차단기가 열려 있는 동안 조립·제출 시도를
 * 쉼 없이 반복한다.
 */
class AssembleDiarizationJobServiceDeferTest :
    DescribeSpec({
        describe("제출이 차단기에 막히면") {
            val state = mockk<DiarizationJobStateHandler>(relaxed = true)
            val properties = mockk<DiarizationProperties>(relaxed = true)
            val planFactory = mockk<MergePlanFactory>()
            val encoder = mockk<MergedAudioEncoder>()
            val api = mockk<PyannoteApi>()
            val claimed = DiarizationJobStateHandler.Claimed("job-1", "note-1", "owner-1")

            every { properties.pyannote.enabled } returns true
            every { state.claim() } returns claimed
            every { state.recordMerged(any(), any(), any(), any()) } returns true
            every { state.beginSubmit(any(), any()) } returns DiarizationJobStateHandler.SubmitStart.STARTED
            every { planFactory.of("note-1") } returns mockk<MergePlan> { every { expectedBytes } returns 320L }
            every { encoder.encode<Unit>(any(), any()) } returns Unit
            val breaker = CircuitBreaker.ofDefaults("pyannote").also { it.transitionToOpenState() }
            every { api.diarize(any()) } throws CallNotPermittedException.createCallNotPermittedException(breaker)

            val service = AssembleDiarizationJobService(
                state,
                mockk<AudioIngestHandler>(relaxed = true),
                planFactory,
                mockk(relaxed = true),
                mockk(relaxed = true),
                encoder,
                api,
                properties,
                Clock.systemUTC(),
            )

            it("lease 를 놓고 집은 잡이 없는 것처럼 false 를 돌려준다") {
                service() shouldBe false

                verify { state.requeue("job-1", "owner-1") }
                verify(exactly = 0) { state.concludeFailed(any(), any(), any(), any()) }
            }
        }
    })
