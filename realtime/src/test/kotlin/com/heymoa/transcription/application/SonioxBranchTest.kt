package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.support.log.LogCapture
import com.heymoa.support.log.StackLogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.TranscriptionContext
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionException
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.slf4j.MDC
import java.net.URI
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class SonioxBranchTest :
    DescribeSpec({
        val frameBytes = 3_200
        val sessionId = "0HZX2K7M9Q4AB"

        fun eventually(timeout: Duration = Duration.ofSeconds(3), condition: () -> Boolean) {
            val deadline = System.nanoTime() + timeout.toNanos()
            while (System.nanoTime() < deadline) {
                if (condition()) return
                Thread.sleep(10)
            }
            check(condition()) { "조건이 ${timeout.toMillis()}ms 안에 참이 되지 않았습니다." }
        }

        val properties = TranscriptionProperties.SonioxProperties(
            apiKey = "key",
            endpoint = URI.create("wss://example.test"),
            model = "stt-rt-v5",
            connectTimeout = Duration.ofSeconds(5),
            finalDrainTimeout = Duration.ofSeconds(10),
            endpointDetection = TranscriptionProperties.EndpointDetectionProperties(2, 0.3, Duration.ofMillis(1500)),
            keepalive = TranscriptionProperties.KeepaliveProperties(Duration.ofSeconds(8), Duration.ofSeconds(60)),
        )

        /**
         * 업체 하나. 진짜 연결처럼 **보낸 것·답하지 않은 것·답한 곳을 따로 센다** — 무엇이든 오면 미답을 0 으로 되돌리고,
         * 오류가 아닌 답이면 답한 곳을 보낸 곳까지 올린다. finish 는 즉시 끝나지 않는다: [finishAnswerAfter] 뒤에 `finished` 가 오고, null 이면 영영 안 온다.
         */
        class FakeProvider {
            inner class Stream(val onEvent: (SonioxRealtimeTranscriptionEvent) -> Unit) {
                val sent = AtomicLong()
                val unanswered = AtomicLong()
                val answered = AtomicLong()
                val connection = mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true).also { connection ->
                    every { connection.sendAudio(any()) } answers {
                        sent.addAndGet(firstArg<ByteArray>().size.toLong())
                        unanswered.addAndGet(firstArg<ByteArray>().size.toLong())
                    }
                    every { connection.unansweredAudioBytes() } answers { unanswered.get() }
                    every { connection.sentAudioBytes() } answers { sent.get() }
                    every { connection.answeredAudioBytes() } answers { answered.get() }
                    every { connection.finish() } answers {
                        finishAnswerAfter?.let { delay ->
                            scheduler.schedule({
                                answer(SonioxRealtimeTranscriptionEvent.Finished)
                            }, delay.toMillis(), TimeUnit.MILLISECONDS)
                        }
                    }
                }

                /** 오류 메시지도 「살아 있다」는 답이지만 소리를 들었다는 뜻은 아니다. */
                fun answer(event: SonioxRealtimeTranscriptionEvent? = null) {
                    unanswered.set(0)
                    if (event !is SonioxRealtimeTranscriptionEvent.Error) answered.set(sent.get())
                    event?.let(onEvent)
                }
            }

            val streams = CopyOnWriteArrayList<Stream>()

            @Volatile
            var failConnects = 0

            /** 다음 연결이 돌아오기 전에 업체가 이 오류를 먼저 보낸다(설정을 읽자마자 거절하는 업체). */
            @Volatile
            var errorBeforeConnectReturns: SonioxRealtimeTranscriptionEvent.Error? = null
            var finishAnswerAfter: Duration? = Duration.ZERO
            val scheduler = Executors.newSingleThreadScheduledExecutor()

            val client = mockk<SonioxRealtimeTranscriptionClient>().also { client ->
                every { client.connect(any(), any(), any(), any()) } answers {
                    if (failConnects > 0) {
                        failConnects--
                        throw SonioxRealtimeTranscriptionException.Connection("down")
                    }
                    Stream(arg(3)).also(streams::add).also { stream ->
                        errorBeforeConnectReturns?.let {
                            errorBeforeConnectReturns = null
                            stream.onEvent(it)
                        }
                    }.connection
                }
            }
        }

        class RecordingListener : SonioxBranch.Listener {
            val states = CopyOnWriteArrayList<Boolean>()
            val gaps = CopyOnWriteArrayList<Triple<TranscriptGap.Kind, Long, Long>>()

            override fun meetingMsOf(captureSamples: Long): Long = captureSamples / 16

            override fun onTokens(tokens: List<TranscriptToken>, toMeetingMs: (Long) -> Long) = Unit

            override fun onStreamEnded(toMeetingMs: (Long) -> Long) = Unit

            override fun onSent(chunkSeq: Int) = Unit

            override fun onState(live: Boolean) {
                states += live
            }

            override fun onGap(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long) {
                gaps += Triple(kind, fromMs, toMs)
            }
        }

        fun SonioxBranch.frame(seq: Int) = offer(seq, seq * 1_600L, ByteArray(frameBytes))

        // 줄을 들여다보는 주기만 줄인다. 백오프·시한은 [nanoTime] 을 민 만큼만 흐른다
        fun branch(
            provider: FakeProvider,
            listener: SonioxBranch.Listener = RecordingListener(),
            epoch: Int = 1,
            nanoTime: () -> Long = System::nanoTime,
        ) = SonioxBranch(sessionId, epoch, provider.client, properties, TranscriptionMetrics(), listener, nanoTime, 10)

        describe("회의 맥락은") {
            val meeting = TranscriptionContext(general = listOf("project" to "주간"), terms = listOf("핀볼"))

            val badRequest = SonioxRealtimeTranscriptionEvent.Error("400", "context too long", "invalid_request")

            fun contextBranch(
                provider: FakeProvider,
                enabled: Boolean,
                listener: SonioxBranch.Listener = RecordingListener(),
                contextOf: (String) -> TranscriptionContext,
            ) = SonioxBranch(
                sessionId,
                1,
                provider.client,
                properties.copy(context = TranscriptionProperties.ContextProperties(meetingEnabled = enabled)),
                TranscriptionMetrics(),
                listener,
                pollMillis = 10,
                contextOf = contextOf,
            )

            it("켠 연결은 조립한 맥락을 업체에 보낸다") {
                val provider = FakeProvider()
                val branch = contextBranch(provider, enabled = true) { meeting }
                try {
                    branch.start()
                    branch.frame(0)
                    eventually { provider.streams.size == 1 }
                    verify { provider.client.connect(any(), any(), meeting, any()) }
                } finally {
                    branch.close(Duration.ofSeconds(3))
                    provider.scheduler.shutdownNow()
                }
            }

            it("끈 연결은 맥락을 조립하지도 보내지도 않는다") {
                val provider = FakeProvider()
                val branch = contextBranch(provider, enabled = false) { error("부르면 안 된다") }
                try {
                    branch.start()
                    branch.frame(0)
                    eventually { provider.streams.size == 1 }
                    verify { provider.client.connect(any(), any(), TranscriptionContext.EMPTY, any()) }
                } finally {
                    branch.close(Duration.ofSeconds(3))
                    provider.scheduler.shutdownNow()
                }
            }

            it("맥락을 싣은 스트림이 답하기 전에 400 을 받으면 장애 없이 맥락 없이 한 번 다시 연다") {
                val provider = FakeProvider()
                val listener = RecordingListener()
                val branch = contextBranch(provider, enabled = true, listener) { meeting }
                try {
                    LogCapture(SonioxBranch::class).use { logs ->
                        branch.start()
                        branch.frame(0)
                        eventually { provider.streams.size == 1 }
                        provider.streams[0].answer(badRequest)
                        // 줄이 비면 다시 열지 않는다. 소리가 계속 오는 상황이다
                        branch.frame(1)
                        eventually { provider.streams.size == 2 }
                        verify(exactly = 1) { provider.client.connect(any(), any(), meeting, any()) }
                        verify(exactly = 1) { provider.client.connect(any(), any(), TranscriptionContext.EMPTY, any()) }
                        listener.states shouldBe emptyList()
                        logs.lines("전사 맥락 때문에 연결 거절", Level.WARN).single() shouldBe
                            "전사 맥락 때문에 연결 거절: 맥락 없이 재연결: sessionId=$sessionId, epoch=1, statusCode=400, errorCode=invalid_request"
                    }
                } finally {
                    branch.close(Duration.ofSeconds(3))
                    provider.scheduler.shutdownNow()
                }
            }

            it("400 바로 뒤에 닫힘이 와도 거절 사유를 잃지 않는다") {
                val provider = FakeProvider()
                val listener = RecordingListener()
                val branch = contextBranch(provider, enabled = true, listener) { meeting }
                try {
                    branch.start()
                    branch.frame(0)
                    eventually { provider.streams.size == 1 }
                    provider.streams[0].answer(badRequest)
                    provider.streams[0].onEvent(SonioxRealtimeTranscriptionEvent.Closed(1000, "bye"))
                    provider.streams[0].onEvent(badRequest)
                    branch.frame(1)
                    eventually { provider.streams.size == 2 }
                    verify(exactly = 1) { provider.client.connect(any(), any(), TranscriptionContext.EMPTY, any()) }
                    listener.states shouldBe emptyList()
                } finally {
                    branch.close(Duration.ofSeconds(3))
                    provider.scheduler.shutdownNow()
                }
            }

            it("연결이 돌아오기 전에 400 이 와도 그 연결에 소리를 보내지 않고 맥락 없이 다시 연다") {
                val provider = FakeProvider().apply { errorBeforeConnectReturns = badRequest }
                val listener = RecordingListener()
                val branch = contextBranch(provider, enabled = true, listener) { meeting }
                try {
                    branch.start()
                    branch.frame(0)
                    eventually { provider.streams.size == 2 }
                    provider.streams[0].sent.get() shouldBe 0
                    verify(exactly = 1) { provider.client.connect(any(), any(), TranscriptionContext.EMPTY, any()) }
                    listener.states shouldBe emptyList()
                } finally {
                    branch.close(Duration.ofSeconds(3))
                    provider.scheduler.shutdownNow()
                }
            }

            it("맥락 없이 다시 연 스트림도 400 이면 더 맥락을 싣지 않고 기존 실패 경로로 간다") {
                val provider = FakeProvider()
                val listener = RecordingListener()
                val branch = contextBranch(provider, enabled = true, listener) { meeting }
                try {
                    branch.start()
                    branch.frame(0)
                    eventually { provider.streams.size == 1 }
                    provider.streams[0].answer(badRequest)
                    branch.frame(1)
                    eventually { provider.streams.size == 2 }
                    provider.streams[1].answer(badRequest)
                    eventually { listener.states == listOf(false) }
                    verify(exactly = 1) { provider.client.connect(any(), any(), meeting, any()) }
                    // 백오프(최소 0.5초) 안이라 세 번째 연결은 아직 없다
                    provider.streams.size shouldBe 2
                } finally {
                    branch.close(Duration.ofSeconds(3))
                    provider.scheduler.shutdownNow()
                }
            }

            it("답한 뒤의 400 이나 400 이 아닌 오류는 맥락을 버리지 않고 기존 실패 경로로 간다") {
                listOf(
                    "answered" to badRequest,
                    "other" to SonioxRealtimeTranscriptionEvent.Error("503", "down", "service_unavailable"),
                )
                    .forEach { (case, error) ->
                        val provider = FakeProvider()
                        val listener = RecordingListener()
                        val branch = contextBranch(provider, enabled = true, listener) { meeting }
                        try {
                            branch.start()
                            branch.frame(0)
                            eventually { provider.streams.size == 1 }
                            if (case == "answered") {
                                provider.streams[0].answer(
                                    SonioxRealtimeTranscriptionEvent.Tokens(
                                        listOf(TranscriptToken("a", 0, 100, true, null, null, emptyMap())),
                                    ),
                                )
                            }
                            provider.streams[0].answer(error)
                            eventually { listener.states == listOf(false) }
                            verify(exactly = 0) {
                                provider.client.connect(any(), any(), TranscriptionContext.EMPTY, any())
                            }
                        } finally {
                            branch.close(Duration.ofSeconds(3))
                            provider.scheduler.shutdownNow()
                        }
                    }
            }

            it("조립이 실패해도 맥락 없이 연결을 연다") {
                val provider = FakeProvider()
                val branch = contextBranch(provider, enabled = true) { error("노트를 못 읽음") }
                try {
                    branch.start()
                    branch.frame(0)
                    eventually { provider.streams.size == 1 }
                    verify { provider.client.connect(any(), any(), TranscriptionContext.EMPTY, any()) }
                } finally {
                    branch.close(Duration.ofSeconds(3))
                    provider.scheduler.shutdownNow()
                }
            }
        }

        describe("상태는") {
            it("연결 실패로 DEGRADED인 갈래가 종료되면 현재 장애 회의 수에서 빠진다") {
                MeterCapture().use { meters ->
                    val name = TranscriptionMetrics.DEGRADED_MEETING_COUNT
                    TranscriptionMetrics()
                    val before = meters.gauge(name)
                    val provider = FakeProvider().apply { failConnects = Int.MAX_VALUE }
                    val listener = RecordingListener()
                    val branch = branch(provider, listener)
                    try {
                        branch.start()
                        branch.frame(0)
                        eventually { listener.states == listOf(false) }
                        meters.gauge(name) shouldBe before + 1
                        branch.close(Duration.ofSeconds(3))
                        meters.gauge(name) shouldBe before
                    } finally {
                        branch.close(Duration.ofSeconds(3))
                        provider.scheduler.shutdownNow()
                    }
                }
            }
            // D-13. 연결 성공에서 LIVE 가 되면 무응답 먹통이 1초짜리 DEGRADED 로 사라진다
            it("다시 연 스트림이 답하기 전에는 DEGRADED 를 유지하고 첫 응답에서 LIVE 로 돌아온다") {
                val now = AtomicLong(System.nanoTime())
                val provider = FakeProvider().apply { failConnects = 1 }
                val listener = RecordingListener()
                MeterCapture().use { meters ->
                    val name = TranscriptionMetrics.DEGRADED_MEETING_COUNT
                    TranscriptionMetrics()
                    val before = meters.gauge(name)
                    val branch = branch(provider, listener, nanoTime = now::get)
                    try {
                        branch.start()
                        repeat(5) { branch.frame(it) }
                        eventually { listener.states == listOf(false) }
                        meters.gauge(name) shouldBe before + 1
                        now.addAndGet(Duration.ofSeconds(1).toNanos())
                        eventually { provider.streams.size == 1 && provider.streams[0].sent.get() > 0 }
                        Thread.sleep(100)
                        listener.states shouldContainExactly listOf(false)
                        provider.streams[0].answer()
                        eventually { listener.states.size == 2 }
                        listener.states shouldContainExactly listOf(false, true)
                        meters.gauge(name) shouldBe before
                    } finally {
                        branch.close(Duration.ofSeconds(3))
                        provider.scheduler.shutdownNow()
                    }
                }
            }

            it("상태 줄은 바뀔 때만 남긴다") {
                val now = AtomicLong(System.nanoTime())
                val provider = FakeProvider().apply { failConnects = 2 }
                val listener = RecordingListener()

                val lines = LogCapture(SonioxBranch::class).use { logs ->
                    val branch = branch(provider, listener, epoch = 2, nanoTime = now::get)
                    branch.start()
                    branch.frame(0)
                    // 백오프(1초·2초)는 시계를 민 만큼만 흐른다. 붙을 때까지 조금씩 민다
                    eventually {
                        now.addAndGet(Duration.ofMillis(200).toNanos())
                        provider.streams.isNotEmpty()
                    }
                    branch.frame(1)
                    eventually { provider.streams[0].sent.get() > 0 }
                    provider.streams[0].answer()
                    eventually { listener.states.lastOrNull() == true }
                    branch.close()
                    logs.lines("전사 업체 상태")
                }

                lines.size shouldBe 2
                listOf(
                    "sessionId=$sessionId",
                    "epoch=2",
                    "from=LIVE",
                    "to=DEGRADED",
                    "cause=connectFailed",
                    "attempt=1",
                )
                    .forEach { key -> check(lines[0].contains(key)) { "$key 가 없습니다: ${lines[0]}" } }
                listOf("from=DEGRADED", "to=LIVE", "attempt=3")
                    .forEach { key -> check(lines[1].contains(key)) { "$key 가 없습니다: ${lines[1]}" } }
            }

            // D-17. 에피소드마다 한 번. 재연결마다 울리면 IRM 이 같은 장애로 수십 번 부른다
            it("DEGRADED 가 60초를 넘으면 에피소드당 ERROR 를 한 줄만 남긴다") {
                val now = AtomicLong(System.nanoTime())
                val provider = FakeProvider().apply { failConnects = Int.MAX_VALUE }
                val listener = RecordingListener()

                val lines = LogCapture(SonioxBranch::class).use { logs ->
                    val branch = branch(provider, listener, nanoTime = now::get)
                    branch.start()
                    branch.frame(0)
                    eventually { listener.states == listOf(false) }

                    now.addAndGet(Duration.ofSeconds(59).toNanos())
                    Thread.sleep(100)
                    logs.lines("전사 업체가 오래 멈췄습니다", Level.ERROR).size shouldBe 0

                    now.addAndGet(Duration.ofSeconds(2).toNanos())
                    eventually { logs.lines("전사 업체가 오래 멈췄습니다", Level.ERROR).isNotEmpty() }
                    now.addAndGet(Duration.ofSeconds(120).toNanos())
                    Thread.sleep(100)
                    branch.close()
                    logs.lines("전사 업체가 오래 멈췄습니다", Level.ERROR)
                }

                lines.size shouldBe 1
                listOf("sessionId=$sessionId", "degradedMs=", "attempts=", "lastCause=connectFailed")
                    .forEach { key -> check(lines[0].contains(key)) { "$key 가 없습니다: ${lines[0]}" } }
            }
        }

        // 가상 스레드는 MDC 를 물려받지 않는다. 안 실으면 녹음 사고의 핵심 줄(연결 실패·갈래 멈춤)이 `| noteId="…"` 타임라인에서 빠진다
        describe("갈래가 남기는 줄은") {
            val noteId = "0HZX2K7M9Q4AN"
            val userId = "0HZX2K7M9Q4AA"

            fun loggedBranch(provider: FakeProvider, contextOf: (String) -> TranscriptionContext) = SonioxBranch(
                sessionId,
                1,
                provider.client,
                properties.copy(context = TranscriptionProperties.ContextProperties(meetingEnabled = true)),
                TranscriptionMetrics(),
                RecordingListener(),
                pollMillis = 10,
                noteId = noteId,
                userId = userId,
                contextOf = contextOf,
            )

            fun StackLogCapture.mdcOf(event: String) =
                events.firstOrNull { it.formattedMessage.startsWith("$event:") }?.mdcPropertyMap

            it("갈래 스레드에서 남겨도 MDC 에 noteId 와 userId 가 실린다") {
                val provider = FakeProvider().apply { failConnects = 1 }
                val branch = loggedBranch(provider) { TranscriptionContext.EMPTY }
                try {
                    StackLogCapture(SonioxBranch::class).use { logs ->
                        branch.start()
                        branch.frame(0)
                        eventually { logs.mdcOf("전사 업체 연결 실패") != null }

                        logs.mdcOf("전사 업체 연결 실패") shouldBe
                            mapOf(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId)
                    }
                } finally {
                    branch.close(Duration.ofSeconds(3))
                    provider.scheduler.shutdownNow()
                }
            }

            it("업체 콜백 스레드에서 남겨도 실리고 그 스레드의 MDC 는 되돌린다") {
                val provider = FakeProvider()
                val branch = loggedBranch(provider) { TranscriptionContext(emptyList(), listOf("핀볼")) }
                try {
                    StackLogCapture(SonioxBranch::class).use { logs ->
                        branch.start()
                        branch.frame(0)
                        eventually { provider.streams.size == 1 }
                        // 콜백은 업체 클라이언트의 스레드가 부른다. 여기서는 이 시험 스레드다
                        provider.streams[0].answer(
                            SonioxRealtimeTranscriptionEvent.Error("400", "context too long", "invalid_request"),
                        )

                        logs.mdcOf("전사 맥락 때문에 연결 거절") shouldBe
                            mapOf(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId)
                        MDC.get(LogContext.NOTE_ID) shouldBe null
                    }
                } finally {
                    branch.close(Duration.ofSeconds(3))
                    provider.scheduler.shutdownNow()
                }
            }
        }

        describe("재연결은") {
            it("백오프에 [0.5, 1.0) 배의 지터를 곱해 기다린다") {
                val delays = List(2_000) { SonioxBranch.reconnectDelay(Duration.ofSeconds(8)).toMillis() }

                delays.forEach { check(it in 4_000 until 8_000) { "범위 밖: $it" } }
                (delays.max() - delays.min()) shouldBeGreaterThan 3_000L
            }
        }

        describe("끊긴 동안 쌓인 줄은") {
            it("마지막 3초만 새 스트림에 보내고 버린 앞부분을 TRIM 공백으로 한 번 알린다") {
                val provider = FakeProvider()
                val listener = RecordingListener()
                val branch = branch(provider, listener)
                (0..59).forEach { branch.frame(it) }

                branch.start()

                eventually { provider.streams.size == 1 && provider.streams[0].sent.get() == 31L * frameBytes }
                listener.gaps shouldContainExactly listOf(Triple(TranscriptGap.Kind.TRIM, 0L, 2_900L))
                branch.close()
            }

            it("가장 새 조각보다 정확히 3초 앞 조각은 남기고 그보다 한 샘플이라도 앞이면 버린다") {
                val provider = FakeProvider()
                val listener = RecordingListener()
                val branch = branch(provider, listener)
                branch.offer(0, 0, ByteArray(frameBytes))
                branch.offer(1, 1, ByteArray(frameBytes))
                branch.offer(2, 48_001, ByteArray(frameBytes))

                branch.start()

                eventually { provider.streams.size == 1 && provider.streams[0].sent.get() == 2L * frameBytes }
                listener.gaps shouldContainExactly listOf(Triple(TranscriptGap.Kind.TRIM, 0L, 100L))
                branch.close()
            }

            // codex astra #10. 백오프 중 stop 이면 줄에 남은 소리가 어느 공백에도 안 들어가 화면이 침묵과 못 가렸다
            it("업체에 못 붙은 채 끝나면 줄에 남은 안 보낸 소리를 TRIM 공백으로 알린다") {
                val provider = FakeProvider().apply { failConnects = Int.MAX_VALUE }
                val listener = RecordingListener()
                val branch = branch(provider, listener)
                (0..9).forEach { branch.frame(it) }
                branch.start()
                eventually { listener.states == listOf(false) }

                branch.finish(Duration.ofSeconds(1))

                eventually { listener.gaps.isNotEmpty() }
                listener.gaps shouldContainExactly listOf(Triple(TranscriptGap.Kind.TRIM, 0L, 1_000L))
            }
        }

        describe("붙어 있는데 보내기가 밀리면") {
            // codex astra #11. 보내기가 느려도 성공하고 업체가 답하면 무응답·시간 초과 둘 다 안 걸려 줄이 끝없이 밀렸다
            it("줄이 3초를 넘는 즉시 앞을 버리고 TRIM 공백으로 알린다") {
                val provider = FakeProvider()
                val listener = RecordingListener()
                val branch = branch(provider, listener)
                branch.start()
                branch.frame(0)
                eventually { provider.streams.size == 1 && provider.streams[0].sent.get() == frameBytes.toLong() }
                val stream = provider.streams[0]
                val entered = java.util.concurrent.CountDownLatch(1)
                val gate = java.util.concurrent.CountDownLatch(1)
                every { stream.connection.sendAudio(any()) } answers {
                    entered.countDown()
                    gate.await(5, TimeUnit.SECONDS)
                    stream.sent.addAndGet(firstArg<ByteArray>().size.toLong())
                    stream.answer()
                }
                branch.frame(1)
                entered.await(5, TimeUnit.SECONDS) shouldBe true

                (2..60).forEach { branch.frame(it) }
                gate.countDown()

                eventually { stream.sent.get() == 33L * frameBytes }
                listener.gaps shouldContainExactly listOf(Triple(TranscriptGap.Kind.TRIM, 200L, 3_000L))
                listener.states shouldBe emptyList()
                branch.close()
            }
        }

        describe("토큰은") {
            it("낸 업체 스트림을 달고 오고 다시 연 스트림은 다른 값을 단다") {
                val provider = FakeProvider()
                val streamIds = CopyOnWriteArrayList<Any?>()
                val listener = object : SonioxBranch.Listener by RecordingListener() {
                    override fun onTokens(tokens: List<TranscriptToken>, toMeetingMs: (Long) -> Long) {
                        tokens.forEach { streamIds += it.extra[TranscriptToken.STREAM] }
                    }
                }
                val token = TranscriptToken("네", 0, 100, true, null, null)
                val branch = branch(provider, listener)
                try {
                    branch.start()
                    branch.frame(0)
                    eventually { provider.streams.size == 1 && provider.streams[0].sent.get() > 0 }
                    provider.streams[0].answer(SonioxRealtimeTranscriptionEvent.Tokens(listOf(token, token)))
                    provider.streams[0].answer(SonioxRealtimeTranscriptionEvent.Tokens(listOf(token)))
                    provider.streams[0].answer(
                        SonioxRealtimeTranscriptionEvent.Error("503", "down", "service_unavailable"),
                    )
                    (1..5).forEach { branch.frame(it) }
                    eventually { provider.streams.size == 2 && provider.streams[1].sent.get() > 0 }
                    provider.streams[1].answer(SonioxRealtimeTranscriptionEvent.Tokens(listOf(token)))
                    eventually { streamIds.size == 4 }

                    val first = streamIds.take(3).toSet().single()
                    val second = streamIds[3]
                    listOf(first, second).forEach { (it as String).matches(Regex("[0-9a-f]{8}")) shouldBe true }
                    (first == second) shouldBe false
                } finally {
                    branch.close(Duration.ofSeconds(3))
                    provider.scheduler.shutdownNow()
                }
            }
        }

        describe("버린 스트림은") {
            it("마지막 응답부터 마지막으로 보낸 곳까지를 UNANSWERED 공백으로 알린다") {
                val provider = FakeProvider()
                val listener = RecordingListener()
                val branch = branch(provider, listener)
                branch.start()
                (0..9).forEach { branch.frame(it) }
                eventually { provider.streams.size == 1 && provider.streams[0].sent.get() == 10L * frameBytes }
                provider.streams[0].answer()
                (10..29).forEach { branch.frame(it) }
                eventually { provider.streams[0].sent.get() == 30L * frameBytes }

                provider.streams[0].answer(SonioxRealtimeTranscriptionEvent.Error("503", "down", "service_unavailable"))

                eventually { listener.gaps.isNotEmpty() }
                listener.gaps shouldContainExactly listOf(Triple(TranscriptGap.Kind.UNANSWERED, 1_000L, 3_000L))
                branch.close()
            }

            it("finish 에 끝내 답이 없으면 시한에 닫고 답하지 않은 꼬리를 UNANSWERED 로 알린다") {
                val provider = FakeProvider().apply { finishAnswerAfter = null }
                val listener = RecordingListener()
                val branch = branch(provider, listener)
                branch.start()
                (0..9).forEach { branch.frame(it) }
                eventually { provider.streams.size == 1 && provider.streams[0].sent.get() == 10L * frameBytes }

                val startedAt = System.nanoTime()
                branch.finish(Duration.ofMillis(300)) shouldBe false

                Duration.ofNanos(System.nanoTime() - startedAt).toMillis() shouldBeLessThan 1_000L
                eventually { listener.gaps.isNotEmpty() }
                listener.gaps shouldContainExactly listOf(Triple(TranscriptGap.Kind.UNANSWERED, 0L, 1_000L))
            }

            it("finish 에 제때 답하면 공백을 남기지 않는다") {
                val provider = FakeProvider().apply { finishAnswerAfter = Duration.ofMillis(200) }
                val listener = RecordingListener()
                val branch = branch(provider, listener)
                branch.start()
                (0..9).forEach { branch.frame(it) }
                eventually { provider.streams.size == 1 && provider.streams[0].sent.get() == 10L * frameBytes }

                branch.finish(Duration.ofSeconds(3)) shouldBe true

                Thread.sleep(100)
                listener.gaps shouldBe emptyList()
            }
        }

        // 인스턴스 합이 동시 Soniox 스트림이고 한도(10, D-19)와 견준다. 끊겨 다시 여는 동안·못 붙은 동안은 칸을 안 쓴다
        describe("동시 스트림 게이지는") {
            val name = "transcription.session.active"

            it("업체 스트림이 열려 있는 동안만 하나로 센다") {
                MeterCapture().use { meters ->
                    val before = meters.gauge(name)
                    val provider = FakeProvider()
                    val branch = branch(provider)
                    branch.start()
                    branch.frame(0)
                    eventually { provider.streams.size == 1 && provider.streams[0].sent.get() > 0 }

                    meters.gauge(name) shouldBe before + 1

                    branch.finish(Duration.ofSeconds(3))
                    eventually { meters.gauge(name) == before }
                }
            }

            it("업체가 끊으면 다시 열기 전까지 빠지고, 붙지 못하면 들지 않는다") {
                val now = AtomicLong(System.nanoTime())
                MeterCapture().use { meters ->
                    val before = meters.gauge(name)
                    val provider = FakeProvider()
                    val branch = branch(provider, nanoTime = now::get)
                    branch.start()
                    branch.frame(0)
                    eventually { provider.streams.size == 1 && provider.streams[0].sent.get() > 0 }
                    provider.failConnects = Int.MAX_VALUE

                    provider.streams[0].answer(SonioxRealtimeTranscriptionEvent.Closed(1011, "gone"))
                    branch.frame(1)

                    eventually { meters.gauge(name) == before }
                    // 백오프를 넘겨 다시 여는 시도를 두 번 넘게 돌린다. 못 붙은 시도는 칸을 안 쓴다. 시도는 시계를 민 뒤의
                    // 시각에서 다음을 잡으므로, 한 번에 몰아 밀지 않고 시도가 쌓일 때까지 밀며 기다린다
                    eventually {
                        now.addAndGet(Duration.ofSeconds(30).toNanos())
                        Int.MAX_VALUE - provider.failConnects >= 2
                    }
                    meters.gauge(name) shouldBe before
                    branch.close()
                }
            }
        }
    })
