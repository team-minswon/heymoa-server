package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.HandoverCutCause
import com.heymoa.transcription.domain.TranscriptToken
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe
import java.time.Duration

class HandoverSenderTest :
    DescribeSpec({
        describe("자른 까닭은") {
            data class Row(val name: String, val facts: CutFacts, val cause: HandoverCutCause) {
                override fun toString() = name
            }
            val caughtUp = CutFacts(
                cutAtEndpoint = false,
                succeeded = true,
                accepted = true,
                keepsUp = true,
                unconfirmed = false,
                socketClosed = false,
            )

            withData(
                Row(
                    "`<end>` 에서 이미 잘랐으면 다른 사정이 있어도 발화 끝",
                    caughtUp.copy(cutAtEndpoint = true, socketClosed = true),
                    HandoverCutCause.ENDPOINT,
                ),
                Row("새 스트림이 따라오고 확정 전인 말이 없으면 상한", caughtUp, HandoverCutCause.CAP),
                Row(
                    "새 스트림이 따라와도 듣기 전부터 확정 전인 말이 있으면 마무리",
                    caughtUp.copy(unconfirmed = true),
                    HandoverCutCause.UNCONFIRMED,
                ),
                Row("새 스트림이 못 따라왔으면 마무리", caughtUp.copy(keepsUp = false), HandoverCutCause.UNHEARD),
                Row("넘겨받았다고 안 적었으면 마무리", caughtUp.copy(accepted = false, keepsUp = false), HandoverCutCause.LEGACY),
                Row(
                    "새 부착이 안 붙었으면 마무리",
                    caughtUp.copy(succeeded = false, accepted = false, keepsUp = false),
                    HandoverCutCause.NO_SUCCESSOR,
                ),
                Row(
                    "옛 소켓이 닫혔으면 새 부착이 안 붙었어도 소켓 닫힘",
                    caughtUp.copy(succeeded = false, accepted = false, keepsUp = false, socketClosed = true),
                    HandoverCutCause.SOCKET_CLOSED,
                ),
                Row(
                    "마무리하는 동안 옛 소켓이 닫혔으면 소켓 닫힘",
                    caughtUp.copy(keepsUp = false, socketClosed = true),
                    HandoverCutCause.SOCKET_CLOSED,
                ),
            ) { (_, facts, cause) -> decideCut(facts) shouldBe cause }
        }

        describe("겹치기 시한은") {
            val waits = TranscriptionWaits(
                handoverAttach = Duration.ofSeconds(5),
                handoverContext = Duration.ofSeconds(3),
                handoverCap = Duration.ofSeconds(16),
                handoverReserve = Duration.ofSeconds(5),
            )
            val second = 1_000_000_000L

            it("드레인 시한이 넉넉하면 새 부착은 reattach 뒤 상한까지, 겹침은 붙은 뒤 상한까지 기다린다") {
                val deadlines = cutDeadlines(reattachedAt = 0, stopAt = 60 * second, waits)

                deadlines.successorBy shouldBe 5 * second
                deadlines.capAt(overlapStartedAt = 5 * second) shouldBe 21 * second
            }

            it("드레인 시한이 겹침 상한보다 먼저 오면 시한에서 남기는 몫 앞에서 자른다") {
                val deadlines = cutDeadlines(reattachedAt = 0, stopAt = 12 * second, waits)

                deadlines.capAt(overlapStartedAt = 2 * second) shouldBe 7 * second
            }

            it("새 부착은 자르기 전에 문맥을 들을 수 있을 때까지만 기다린다") {
                val deadlines = cutDeadlines(reattachedAt = 0, stopAt = 10 * second, waits)

                deadlines.successorBy shouldBe 2 * second
            }
        }

        describe("자를 `<end>` 는") {
            fun t(startMs: Long, endMs: Long, final: Boolean = true) =
                TranscriptToken("말", startMs, endMs, final, null, null)
            val end = TranscriptToken(TranscriptToken.END_MARKER, 0, 0, true, null, null)
            val stall = Duration.ofSeconds(3)

            data class Row(
                val name: String,
                val tokens: List<TranscriptToken>,
                val lastFinalEndMs: Long?,
                val cutFromMs: Long?,
                val successorHeardMs: Long?,
                val index: Int?,
                val lastAfter: Long?,
            ) {
                override fun toString() = name
            }

            withData(
                Row("새 부착이 붙기 전이면 안 자르고 끝 확정만 적는다", listOf(t(0, 900), end), null, null, 10_000, null, 900),
                Row("문맥을 지난 확정 뒤의 `<end>` 에서 자른다", listOf(t(0, 900), end), null, 900, 900, 1, 900),
                Row("문맥 앞 확정 뒤의 `<end>` 는 건너뛴다", listOf(t(0, 800), end), null, 900, 10_000, null, 800),
                Row("앞 응답의 확정으로도 자른다", listOf(end), 950, 900, 950, 0, 950),
                Row("새 스트림이 멈춤 폭 넘게 뒤처졌으면 건너뛴다", listOf(t(0, 5_000), end), null, 900, 1_999, null, 5_000),
                Row("새 스트림이 멈춤 폭 안이면 자른다", listOf(t(0, 5_000), end), null, 900, 2_000, 1, 5_000),
                Row("새 스트림이 들은 끝을 모르면 안 자른다", listOf(t(0, 5_000), end), null, 900, null, null, 5_000),
                Row(
                    "확정 전 글자는 자를 자리가 아니다",
                    listOf(t(0, 900), t(1_000, 1_200, final = false), end),
                    null,
                    900,
                    10_000,
                    2,
                    900,
                ),
                Row(
                    "첫 자를 자리에서 멈추고 그 뒤 확정은 안 센다",
                    listOf(t(0, 950), end, t(1_000, 1_500), end),
                    null,
                    900,
                    10_000,
                    1,
                    950,
                ),
            ) { row ->
                val scan = scanForCut(row.tokens, { it }, row.lastFinalEndMs, row.cutFromMs) {
                    successorHeard(row.successorHeardMs, it, stall)
                }

                scan shouldBe EndpointScan(row.index, row.lastAfter)
            }
        }
    })
