package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.InMemoryAgentChatEventLog.Companion.SAFETY_VALVE_EVENTS
import com.heymoa.agentchat.application.InMemoryAgentChatEventLog.Companion.SETTLED_EVENTS_KEPT
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.infra.AgentChatMetrics
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 로그가 덮는 것은 **나중에 붙은 쪽이 읽는 과거**다. 링([AgentChatEventBuffer])과 갈라져 있고,
 * 갈라 둔 이유는 **지우는 규칙이 다르기 때문**이다.
 */
class InMemoryAgentChatEventLogTest :
    DescribeSpec({
        val now = Instant.parse("2026-08-25T00:00:00Z")

        fun fixture(): Triple<InMemoryAgentChatEventLog, AgentChatTurnRepository, AgentChatMetrics> {
            val turnRepository = mockk<AgentChatTurnRepository>()
            val metrics = mockk<AgentChatMetrics>(relaxed = true)
            val log = InMemoryAgentChatEventLog(Clock.fixed(now, ZoneOffset.UTC), turnRepository, metrics)
            return Triple(log, turnRepository, metrics)
        }

        fun frames(chatId: String, seqs: IntRange, name: String = "token") =
            seqs.map { AgentChatEvent(chatId, it.toLong(), name, """{"delta":"x"}""") }

        fun closing(chatId: String, seq: Long) = AgentChatEvent(chatId, seq, "message_end", """{"messageId":"m"}""")

        describe("재생을 읽으면") {
            it("목록과 바닥을 한 값으로 준다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..5))

                val replay = log.readAfter("c1", 2)

                replay.events.map { it.seq } shouldBe listOf(3L, 4L, 5L)
                replay.floor shouldBe 0L
            }

            it("아무것도 안 버렸으면 바닥이 0 이다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..3))

                log.readAfter("c1", 0).floor shouldBe 0L
            }

            it("모르는 대화는 빈 목록과 바닥 0 이다") {
                val (log, _, _) = fixture()

                val replay = log.readAfter("없는대화", 0)

                replay.events shouldBe emptyList()
                replay.floor shouldBe 0L
            }

            /* 커서가 이미 끝을 가리키면 줄 것이 없다. **에러가 아니다** — 흔한 재접속이다. */
            it("커서가 마지막이면 빈 목록을 준다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..3))

                log.readAfter("c1", 3).events shouldBe emptyList()
            }

            /*
             * `after < floor` 이면 그 사이가 이미 없다는 뜻이다. 호출부(APP-486)가 이 둘을
             * 비교해 재생 대신 히스토리 재조회로 보낸다 — **갈라 읽으면 그 판정이 틀린다.**
             */
            it("커서가 바닥보다 아래면 재생으로 못 메운다는 것이 드러난다") {
                val (log, _, _) = fixture()
                log.appendAll(
                    frames("c1", 1..999) + closing("c1", 1000) + frames("c1", 1001..(SETTLED_EVENTS_KEPT + 5)),
                )

                val replay = log.readAfter("c1", 0)

                (replay.floor > 0L) shouldBe true
                (0L < replay.floor) shouldBe true
                replay.events.first().seq shouldBe replay.floor + 1
            }
        }

        describe("굳은 마지막 번호는") {
            it("마지막으로 넣은 프레임의 번호다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..5))

                log.maxSeq("c1") shouldBe 5L
            }

            it("아무것도 안 굳었으면 null 이다") {
                val (log, _, _) = fixture()

                log.maxSeq("없는대화").shouldBeNull()
            }

            /*
             * ⚠️ 블록 천장(`agent_chats.last_seq`)이 아니다. 커서가 미래를 가리키면 지금 블록의
             * 남은 이벤트를 「이보다 큰 것만」 필터가 **에러 없이 전부 버린다.**
             */
            it("굳은 것만 센다 — 발급했지만 아직 안 굳은 번호는 안 센다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..3))

                log.maxSeq("c1") shouldBe 3L
            }
        }

        describe("트리밍은") {
            it("확정된 턴의 프레임부터 버리고 버린 마지막 번호가 바닥이 된다") {
                val (log, _, _) = fixture()
                val settled = frames("c1", 1..999) + closing("c1", 1000)
                log.appendAll(settled + frames("c1", 1001..(SETTLED_EVENTS_KEPT + 3)))

                val replay = log.readAfter("c1", 0)

                replay.events.size shouldBe SETTLED_EVENTS_KEPT
                replay.floor shouldBe 3L
                replay.events.first().seq shouldBe 4L
            }

            /*
             * **긴 답 하나가 자기 앞부분을 스스로 버리면** 아직 아무도 다 못 받은 답에 구멍이
             * 나고, 그 구멍은 무증상으로 샌다.
             */
            it("살아 있는 턴의 프레임은 개수로 안 버린다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..(SETTLED_EVENTS_KEPT + 500)))

                val replay = log.readAfter("c1", 0)

                replay.events.size shouldBe SETTLED_EVENTS_KEPT + 500
                replay.floor shouldBe 0L
            }

            /* 보관 정책이 아니라 **폭주 방어**다 — 끝나지 않는 턴이 힙을 다 먹는 것을 막는다. */
            it("폭주 방어 상한에 닿으면 살아 있는 턴의 것도 버린다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..(SAFETY_VALVE_EVENTS + 10)))

                val replay = log.readAfter("c1", 0)

                replay.events.size shouldBe SAFETY_VALVE_EVENTS
                replay.floor shouldBe 10L
            }

            /* **링과 같은 이름으로 센다.** 둘 다 「재생이 닿지 못하는 구간이 생겼다」다. */
            it("버릴 때마다 넘침 지표를 센다") {
                val (log, _, metrics) = fixture()
                log.appendAll(
                    frames("c1", 1..999) + closing("c1", 1000) + frames("c1", 1001..(SETTLED_EVENTS_KEPT + 3)),
                )

                verify(exactly = 3) {
                    metrics.bufferEvicted(AgentChatMetrics.EVICT_REASON_OVERFLOW)
                }
            }

            it("한 번도 안 넘치면 지표가 안 움직인다") {
                val (log, _, metrics) = fixture()
                log.appendAll(frames("c1", 1..10))

                verify(exactly = 0) { metrics.bufferEvicted(any()) }
            }
        }

        describe("청소는") {
            it("도는 턴이 있는 대화를 조용해도 안 버린다") {
                val (log, turnRepository, _) = fixture()
                log.appendAll(frames("c1", 1..3))
                every { turnRepository.findLiveByChatId("c1") } returns mockk<AgentChatTurn>()

                log.deleteSettledBefore(now.plusSeconds(1)) shouldBe 0
                log.maxSeq("c1") shouldBe 3L
            }

            it("조용하고 도는 턴이 없는 대화를 버린다") {
                val (log, turnRepository, _) = fixture()
                log.appendAll(frames("c1", 1..3))
                every { turnRepository.findLiveByChatId("c1") } returns null

                log.deleteSettledBefore(now.plusSeconds(1)) shouldBe 1
                log.maxSeq("c1").shouldBeNull()
            }

            /* 순서를 뒤집으면 tick 마다 **모든 대화에** 쿼리가 하나씩 난다. */
            it("조용하지 않으면 턴 행을 아예 안 읽는다") {
                val (log, turnRepository, _) = fixture()
                log.appendAll(frames("c1", 1..3))

                log.deleteSettledBefore(now.minusSeconds(1)) shouldBe 0

                verify(exactly = 0) { turnRepository.findLiveByChatId(any()) }
            }

            it("대화가 여럿이면 조건에 맞는 것만 버린다") {
                val (log, turnRepository, _) = fixture()
                log.appendAll(frames("c1", 1..3))
                log.appendAll(frames("c2", 1..3))
                every { turnRepository.findLiveByChatId("c1") } returns mockk<AgentChatTurn>()
                every { turnRepository.findLiveByChatId("c2") } returns null

                log.deleteSettledBefore(now.plusSeconds(1)) shouldBe 1

                log.maxSeq("c1") shouldBe 3L
                log.maxSeq("c2").shouldBeNull()
            }
        }

        /*
         * **번호는 연속이 아니다.** 재시작하면 남은 블록이 통째로 버려지고, 턴 경계에서도
         * 구멍이 난다. 커서가 「이보다 큰 것만」이라 무해한 것이 이 설계의 전제이므로,
         * 로그가 그 구멍을 **정상으로** 다루는지 여기서 못박는다.
         */
        describe("번호에 구멍이 나도") {
            it("재생이 그대로 이어진다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..3) + frames("c1", 1001..1002))

                log.readAfter("c1", 3).events.map { it.seq } shouldBe listOf(1001L, 1002L)
            }

            it("구멍 안을 가리키는 커서도 그 뒤부터 준다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..3) + frames("c1", 1001..1002))

                log.readAfter("c1", 500).events.map { it.seq } shouldBe listOf(1001L, 1002L)
            }

            it("굳은 마지막 번호는 개수가 아니라 번호다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..3) + frames("c1", 1001..1002))

                log.maxSeq("c1") shouldBe 1002L
            }
        }

        /*
         * **로그가 넘쳐도 턴은 안 죽는다.** 폭주 방어는 「무엇을 재생할 수 있나」를 줄일 뿐
         * 「무엇이 돌고 있나」를 안 건드린다 — 여기서 턴을 굳히면 긴 답 하나가 자기 로그를
         * 넘겼다는 이유로 죽는다.
         */
        describe("폭주 방어는") {
            it("턴 행을 아예 안 읽는다") {
                val (log, turnRepository, _) = fixture()

                log.appendAll(frames("c1", 1..(SAFETY_VALVE_EVENTS + 10)))

                verify(exactly = 0) { turnRepository.findLiveByChatId(any()) }
                verify(exactly = 0) { turnRepository.settle(any(), any(), any(), any()) }
            }
        }

        describe("대화 경계는") {
            it("번호가 같아도 서로 안 섞인다") {
                val (log, _, _) = fixture()
                log.appendAll(frames("c1", 1..3))
                log.appendAll(frames("c2", 1..2))

                log.readAfter("c1", 0).events.size shouldBe 3
                log.readAfter("c2", 0).events.size shouldBe 2
            }

            /* 계약은 「한 묶음은 한 대화」지만, 어겨도 **조용히 섞이지는 않게** 가른다. */
            it("한 묶음에 여러 대화가 섞여 와도 갈라 넣는다") {
                val (log, _, _) = fixture()

                log.appendAll(frames("c1", 1..2) + frames("c2", 5..5) + frames("c1", 3..3))

                log.readAfter("c1", 0).events.map { it.seq } shouldBe listOf(1L, 2L, 3L)
                log.readAfter("c2", 0).events.map { it.seq } shouldBe listOf(5L)
            }

            it("빈 목록을 넣어도 대화가 안 생긴다") {
                val (log, _, _) = fixture()

                log.appendAll(emptyList())

                log.maxSeq("c1").shouldBeNull()
            }
        }

        /*
         * 발행부가 넷(릴레이·취소·워치독·컨트롤러)이라 **서로 다른 스레드가 같은 대화에
         * 굳힌다.** 프레임이 유실되면 재생에 구멍이 나고 오류가 안 난다.
         */
        describe("동시에 굳혀도") {
            it("프레임이 하나도 안 사라진다") {
                val (log, _, _) = fixture()
                val count = 400
                val pool = Executors.newFixedThreadPool(8)
                try {
                    (1..count).map { seq -> pool.submit(Callable { log.appendAll(frames("c1", seq..seq)) }) }
                        .forEach { it.get(30, TimeUnit.SECONDS) }

                    log.readAfter("c1", 0).events.map { it.seq }.toSet().size shouldBe count
                } finally {
                    pool.shutdownNow()
                }
            }

            it("굳히는 중에 읽어도 목록과 바닥이 서로 안 어긋난다") {
                val (log, _, _) = fixture()
                val pool = Executors.newFixedThreadPool(4)
                try {
                    val writer = pool.submit {
                        (1..2_000L).forEach { log.appendAll(listOf(AgentChatEvent("c1", it, "token", "{}"))) }
                    }
                    val readers = (1..3).map {
                        pool.submit(
                            Callable {
                                repeat(200) {
                                    val replay = log.readAfter("c1", 0)
                                    // 바닥보다 큰 것만 목록에 있다 — 갈라 읽으면 여기가 깨진다.
                                    replay.events.all { event -> event.seq > replay.floor } shouldBe true
                                }
                                true
                            },
                        )
                    }
                    writer.get(30, TimeUnit.SECONDS)
                    readers.forEach { it.get(30, TimeUnit.SECONDS) shouldBe true }
                } finally {
                    pool.shutdownNow()
                }
            }
        }
    })
