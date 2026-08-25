package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * 프레임이 나가는 유일한 문. 셋을 한 자리에 묶은 것이 요점이다 — 번호 붙이기 · 링에 밀기 ·
 * 굳힐 때가 되면 로그로 넘기기. **발행부 넷이 이것을 각각 기억하면 한 곳이 빠진다.**
 */
class AgentChatEventPublishHandlerTest :
    DescribeSpec({
        val now = Instant.parse("2026-08-25T00:00:00Z")

        fun fixture(): Triple<AgentChatEventPublishHandler, AgentChatEventBuffer, AgentChatEventLog> {
            val allocator = mockk<AgentChatSeqAllocator>()
            var seq = 0L
            every { allocator.next(any()) } answers { ++seq }
            val buffer = AgentChatEventBuffer(Clock.fixed(now, ZoneOffset.UTC), mockk(relaxed = true))
            val log = mockk<AgentChatEventLog>(relaxed = true)
            return Triple(AgentChatEventPublishHandler(allocator, buffer, log), buffer, log)
        }

        describe("발행하면") {
            it("번호가 순서대로 붙는다") {
                val (handler, buffer, _) = fixture()

                handler.publish("c1", "token", """{"delta":"안"}""")
                handler.publish("c1", "token", """{"delta":"녕"}""")

                val flushed = mutableListOf<AgentChatEvent>()
                buffer.flushPending("c1") { flushed += it }
                flushed.map { it.seq } shouldBe listOf(1L, 2L)
            }

            /*
             * 주기 플러시를 기다리면 그 사이에 붙은 재접속이 「끝났다」를 못 받아 절대 상한까지
             * 스피너를 본다. 게다가 터미널 직후가 곧 릴레이가 죽는 순간이라 **그 뒤에 플러시를
             * 부를 사람이 없다.**
             */
            it("스트림을 닫는 프레임은 그 자리에서 굳는다") {
                val (handler, _, log) = fixture()

                handler.publish("c1", "message_end", """{"messageId":"m1"}""")

                verify(exactly = 1) { log.appendAll(match { it.map { e -> e.name } == listOf("message_end") }) }
            }

            it("실패와 취소도 그 자리에서 굳는다") {
                val (handler, _, log) = fixture()

                handler.publish("c1", "turn_failed", """{"turnId":"t1"}""")
                handler.publish("c1", "turn_cancelled", """{"turnId":"t2"}""")

                verify(exactly = 2) { log.appendAll(any()) }
            }

            /* 토큰마다 굳히면 답 한 번에 수백 번 로그를 친다. 주기 플러시가 그것을 모은다. */
            it("중간 프레임은 그 자리에서 안 굳는다") {
                val (handler, _, log) = fixture()

                handler.publish("c1", "token", """{"delta":"안"}""")

                verify(exactly = 0) { log.appendAll(any()) }
            }

            /*
             * 터미널 하나가 그때까지 쌓인 것을 **통째로** 데려간다. 앞의 것을 두고 가면
             * 재생이 답의 꼬리만 준다.
             */
            it("터미널이 앞에 쌓인 것까지 같이 굳힌다") {
                val (handler, _, log) = fixture()

                handler.publish("c1", "token", """{"delta":"안"}""")
                handler.publish("c1", "token", """{"delta":"녕"}""")
                handler.publish("c1", "message_end", """{"messageId":"m1"}""")

                verify(exactly = 1) { log.appendAll(match { it.map { e -> e.seq } == listOf(1L, 2L, 3L) }) }
            }
        }

        describe("주기 플러시는") {
            it("쌓인 것을 번호 순서로 넘긴다") {
                val (handler, _, log) = fixture()
                handler.publish("c1", "token", """{"delta":"안"}""")
                handler.publish("c1", "token", """{"delta":"녕"}""")

                handler.flushPending("c1")

                verify(exactly = 1) { log.appendAll(match { it.map { e -> e.seq } == listOf(1L, 2L) }) }
            }

            it("굳힐 것이 없으면 로그를 아예 안 친다") {
                val (handler, _, log) = fixture()

                handler.flushPending("c1")

                verify(exactly = 0) { log.appendAll(any()) }
            }
        }

        /*
         * 발행부가 넷이라 **서로 다른 스레드가 같은 대화에 발행한다.** 번호를 임계 구역 밖에서
         * 뽑으면 「번호를 받았지만 아직 안 밀었다」는 창이 생기고, 그 사이에 더 큰 번호가 먼저
         * 밀린다 — 로그가 [101, 100] 순으로 굳고 재생을 받은 브라우저의 커서가 100 에서 멈춰
         * **다음 재접속이 101 을 또 받는다.**
         *
         * 이 검사는 그 창을 **일부러 벌려** 재현한다. 번호를 밖에서 뽑는 구현으로 되돌리면
         * 곧바로 빨개진다.
         */
        describe("동시에 발행해도") {
            it("굳는 순서가 번호 순서와 안 갈린다") {
                val allocator = mockk<AgentChatSeqAllocator>()
                val issued = java.util.concurrent.atomic.AtomicLong()
                every { allocator.next(any()) } answers {
                    val seq = issued.incrementAndGet()
                    // 번호를 받은 뒤 미는 사이의 창. 임계 구역 안이면 아무 일도 안 일어난다.
                    Thread.sleep(1)
                    seq
                }
                val buffer = AgentChatEventBuffer(Clock.fixed(now, ZoneOffset.UTC), mockk(relaxed = true))
                val committed = java.util.concurrent.ConcurrentLinkedQueue<Long>()
                val log = mockk<AgentChatEventLog>()
                every { log.appendAll(any()) } answers {
                    firstArg<List<AgentChatEvent>>().forEach { committed += it.seq }
                }
                val handler = AgentChatEventPublishHandler(allocator, buffer, log)

                val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
                try {
                    (1..80).map { pool.submit { handler.publish("c1", "token", "{}") } }
                        .forEach { it.get(30, java.util.concurrent.TimeUnit.SECONDS) }
                    handler.flushPending("c1")
                } finally {
                    pool.shutdownNow()
                }

                committed.toList() shouldBe committed.toList().sorted()
                committed.size shouldBe 80
            }
        }

        /*
         * **발행 × 플러시 × 트리밍이 동시에 도는 자리.** 셋이 겹치면 각각은 맞는데 합쳐서
         * 틀리는 실패가 나온다 — 트리밍이 앞을 자르는 사이에 플러시가 뒤를 붙이면 바닥은
         * 옛것이고 목록은 새것이 되고, 그 상태로 나간 재생은 **구멍을 이미 받은 것으로** 친다.
         *
         * 링과 로그를 목이 아니라 실물로 세운다. 목으로는 이 조합이 성립하지 않는다.
         */
        describe("발행과 플러시와 트리밍이 겹쳐도") {
            it("굳은 번호가 오름차순이고 바닥과 목록이 안 어긋난다") {
                val allocator = mockk<AgentChatSeqAllocator>()
                val issued = java.util.concurrent.atomic.AtomicLong()
                every { allocator.next(any()) } answers { issued.incrementAndGet() }
                val buffer = AgentChatEventBuffer(Clock.fixed(now, ZoneOffset.UTC), mockk(relaxed = true))
                val log = InMemoryAgentChatEventLog(
                    Clock.fixed(now, ZoneOffset.UTC),
                    mockk(relaxed = true),
                    mockk(relaxed = true),
                )
                val handler = AgentChatEventPublishHandler(allocator, buffer, log)

                val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
                try {
                    // 상한을 넘겨 트리밍이 실제로 돌게 한다. 50 프레임마다 턴이 끝나므로
                    // 「확정된 턴의 프레임부터 버린다」 규칙이 걸린다.
                    val publishers = (1..InMemoryAgentChatEventLog.SETTLED_EVENTS_KEPT + 500).map { i ->
                        pool.submit {
                            if (i % 50 == 0) {
                                handler.publish("c1", "message_end", """{"messageId":"m$i"}""")
                            } else {
                                handler.publish("c1", "token", "{}")
                            }
                        }
                    }
                    val readers = (1..3).map {
                        pool.submit(
                            java.util.concurrent.Callable {
                                repeat(300) {
                                    val replay = log.readAfter("c1", 0)
                                    // 바닥보다 큰 것만 목록에 있다 — 갈라 읽으면 여기가 깨진다.
                                    replay.events.all { e -> e.seq > replay.floor } shouldBe true
                                    // 굳은 것은 언제 읽어도 오름차순이다.
                                    replay.events.map { e -> e.seq } shouldBe replay.events.map { e -> e.seq }.sorted()
                                }
                                true
                            },
                        )
                    }
                    publishers.forEach { it.get(60, java.util.concurrent.TimeUnit.SECONDS) }
                    readers.forEach { it.get(60, java.util.concurrent.TimeUnit.SECONDS) shouldBe true }
                    handler.flushPending("c1")
                } finally {
                    pool.shutdownNow()
                }

                val replay = log.readAfter("c1", 0)
                // 상한 위로 안 넘는다.
                (replay.events.size <= InMemoryAgentChatEventLog.SETTLED_EVENTS_KEPT) shouldBe true
                // 버린 것이 있으면 바닥이 올라가 있고, 목록의 첫 번호가 그보다 크다.
                (replay.floor > 0L) shouldBe true
                (replay.events.first().seq > replay.floor) shouldBe true
                // 마지막까지 하나도 안 새고 굳었다.
                log.maxSeq("c1") shouldBe issued.get()
            }
        }

        describe("대화 경계는") {
            /* 번호가 대화 스코프라 두 대화가 같은 번호를 갖는 것이 정상이다. */
            it("한 대화의 플러시가 다른 대화 것을 안 데려간다") {
                val (handler, _, log) = fixture()
                handler.publish("c1", "token", "{}")
                handler.publish("c2", "token", "{}")

                handler.flushPending("c1")

                verify(exactly = 1) { log.appendAll(match { it.all { e -> e.chatId == "c1" } }) }
            }
        }
    })
