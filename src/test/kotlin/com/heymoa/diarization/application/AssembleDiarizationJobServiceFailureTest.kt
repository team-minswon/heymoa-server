package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.MergePlan
import com.heymoa.diarization.infra.pyannote.PyannoteApi
import com.heymoa.shared.infra.DiarizationProperties
import com.heymoa.support.log.StackLogCapture
import com.heymoa.transcription.application.AudioIngestHandler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException
import java.io.IOException
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.time.Clock

/**
 * 조립이 왜 멈췄는지에 따라 잡의 운명이 갈린다.
 *
 * - **종료(배포)로 끊긴 것은 일반 실패로 굳히지 않는다.** 제출 전인지 뒤인지는 잡의 잠금 아래에서 가른다 —
 *   그 판정 자체는 `DiarizationJobInterruptTest`, 실제 소켓·인터럽트로는 `AssembleDiarizationJobServiceIT` 가 본다.
 * - **진짜 실패는 확인 대기로 보내되 lease 주인만** 보낸다. 15분을 넘겨 남이 다시 집은 뒤 늦게 실패한 작업자가
 *   새 작업자의 잡을 덮으면 정상 제출이 사라진다.
 */
class AssembleDiarizationJobServiceFailureTest :
    DescribeSpec({
        val claimed = DiarizationJobStateHandler.Claimed("job-1", "note-1", "owner-1")

        fun service(
            state: DiarizationJobStateHandler,
            encoder: MergedAudioEncoder,
            api: PyannoteApi = mockk(),
        ): AssembleDiarizationJobService {
            val properties = mockk<DiarizationProperties>(relaxed = true)
            val planFactory = mockk<MergePlanFactory>()
            every { properties.pyannote.enabled } returns true
            every { state.claim() } returns claimed
            every { state.isDeletedWithNote(any()) } returns false
            every { state.beginSubmit(any(), any()) } returns DiarizationJobStateHandler.SubmitStart.STARTED
            every { planFactory.of("note-1") } returns mockk<MergePlan> { every { expectedBytes } returns 320L }
            return AssembleDiarizationJobService(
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
        }

        fun serviceFailingWith(state: DiarizationJobStateHandler, failure: Throwable) =
            service(state, mockk { every { encode<Unit>(any(), any()) } throws failure })

        describe("조립 도중 스레드가 인터럽트되면") {
            it("실패로 확정하지 않고 lease 를 놓아 다시 집히게 한다") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                val service = serviceFailingWith(state, InterruptedException())

                service() shouldBe false

                verify { state.settleInterruptedAssembly("job-1", "owner-1", any()) }
                verify(exactly = 0) { state.concludeFailed(any(), any(), any(), any()) }
                // 종료 신호를 삼키면 드레이너가 멈추지 않는다
                Thread.interrupted() shouldBe true
            }

            it("원인 사슬 안의 인터럽트도 같게 본다 (S3·파이프 읽기가 감싸 던진다)") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                val service = serviceFailingWith(state, RuntimeException("읽기 중단", InterruptedException()))

                service() shouldBe false

                verify { state.settleInterruptedAssembly("job-1", "owner-1", any()) }
                verify(exactly = 0) { state.concludeFailed(any(), any(), any(), any()) }
                Thread.interrupted() shouldBe true
            }
        }

        describe("업체 제출 호출 도중 스레드가 인터럽트되면") {
            // Spring 의 JDK 클라이언트는 인터럽트를 IOException 으로 감싸고 인터럽트 표시를 다시 세운 채 던진다.
            // 이것을 일반 실패로 보면 종료 신호를 삼키고, 판정을 잡에 안 맡기면 제출 뒤인지 모른다
            it("종료로 보고 잡의 잠금 아래 판정에 맡긴 뒤 종료 신호를 되살린다. 다시 제출하지 않는다") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                every { state.recordMerged(any(), any(), any(), any()) } returns true
                val api = mockk<PyannoteApi>()
                every { api.diarize(any()) } answers {
                    Thread.currentThread().interrupt()
                    throw ResourceAccessException(
                        "I/O error",
                        IOException("Request was interrupted", InterruptedException()),
                    )
                }
                val encoder = object : MergedAudioEncoder {
                    override fun <T> encode(feed: (OutputStream) -> Unit, use: (Path) -> T): T =
                        use(Path.of("merged.flac"))
                }
                val service = service(state, encoder, api)

                service() shouldBe false

                verify(exactly = 1) { api.diarize(any()) }
                verify { state.settleInterruptedAssembly("job-1", "owner-1", any()) }
                verify(exactly = 0) { state.concludeFailed(any(), any(), any(), any()) }
                verify(exactly = 0) { state.requeue(any(), any()) }
                Thread.interrupted() shouldBe true
            }
        }

        describe("JVM Error 가 나면") {
            it("영구 실패로 닫지 않고 다시 던져 lease 만료 뒤 다시 집히게 둔다") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                val service = serviceFailingWith(state, OutOfMemoryError("Java heap space"))

                shouldThrow<OutOfMemoryError> { service() }

                verify(exactly = 0) { state.concludeFailed(any(), any(), any(), any()) }
                verify(exactly = 0) { state.settleInterruptedAssembly(any(), any(), any()) }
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

                verify { state.concludeFailed("job-1", "읽기 실패", "assembly_failed", "owner-1") }
                verify(exactly = 0) { state.settleInterruptedAssembly(any(), any(), any()) }
                Thread.interrupted() shouldBe false
            }
        }

        describe("종료 신호로 끊긴 뒤 잡 상태를 못 남겨도") {
            it("배포마다 ERROR 를 내지 않고 다음 주기(lease 만료)에 다시 집히도록 둔다") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                every { state.settleInterruptedAssembly(any(), any(), any()) } throws IllegalStateException("커넥션 없음")
                val service = serviceFailingWith(state, InterruptedException())

                service() shouldBe false

                verify(exactly = 0) { state.concludeFailed(any(), any(), any(), any()) }
                Thread.interrupted() shouldBe true
            }
        }

        describe("조립이 진짜로 실패하면") {
            it("lease 주인으로서 확인 대기로 보낸다") {
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)
                val service = serviceFailingWith(state, IllegalStateException("boom"))

                service() shouldBe true

                verify { state.concludeFailed("job-1", "boom", "assembly_failed", "owner-1") }
                verify(exactly = 0) { state.settleInterruptedAssembly(any(), any(), any()) }
            }

            it("업체 응답 본문이 담긴 예외는 스택 없이 예외 이름과 상태 코드만 로그에 남긴다") {
                val leak = "민감한응답본문"
                val failure = HttpServerErrorException.create(
                    HttpStatus.BAD_GATEWAY,
                    "Bad Gateway",
                    HttpHeaders.EMPTY,
                    leak.toByteArray(),
                    StandardCharsets.UTF_8,
                )
                val state = mockk<DiarizationJobStateHandler>(relaxed = true)

                StackLogCapture(AssembleDiarizationJobService::class).use { logs ->
                    serviceFailingWith(state, failure)()

                    val rendered = logs.rendered()
                    rendered.contains("화자 분리 조립 실패") shouldBe true
                    rendered.contains("exception=BadGateway") shouldBe true
                    rendered.contains("status=502") shouldBe true
                    rendered.contains(leak) shouldBe false
                }
            }
        }
    })
