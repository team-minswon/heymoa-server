package com.heymoa.transcription.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

class UtteranceAccumulatorTest :
    DescribeSpec({
        fun token(text: String, startMs: Long, endMs: Long, isFinal: Boolean) =
            TranscriptToken(text, startMs, endMs, isFinal, confidence = null, language = null)

        describe("발화 누적기는") {
            it("발화 끝 표시가 오기 전에는 발화를 안 낸다") {
                val accumulator = UtteranceAccumulator()

                val result = accumulator.accept(listOf(token("오늘", 0, 400, true))) { 0 + it }

                result.completed.shouldBeEmpty()
                result.confirmedText shouldBe "오늘"
                result.pendingText shouldBe ""
            }

            it("발화 끝 표시에서 확정 토큰을 발화 하나로 낸다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("오늘", 0, 400, true))) { it }

                val result = accumulator.accept(listOf(token(TranscriptToken.END_MARKER, 400, 400, true))) { it }

                val utterance = result.completed.single()
                utterance.text shouldBe "오늘"
                utterance.startedAtMs shouldBe 0
                utterance.endedAtMs shouldBe 400
                // 표시는 텍스트에도 토큰 원본에도 안 들어간다
                utterance.tokens.map { it.text } shouldBe listOf("오늘")
            }

            // 끝은 배타적이다. 캡처 구멍(닻) 바로 앞에서 끝난 토큰의 끝을 다음 닻으로 되짚으면 구멍만큼 늘어난다
            it("캡처 구멍 바로 앞에서 끝난 발화의 끝은 구멍 뒤로 넘어가지 않는다") {
                val clock = StreamClock().apply {
                    sent(captureSamples = 0, samples = 1_600)
                    sent(captureSamples = 16_000, samples = 1_600)
                }
                val toMeetingMs = { streamMs: Long -> checkNotNull(clock.captureSamplesAt(streamMs)) / 16 }
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("오늘", 0, 100, true)), toMeetingMs)

                val result = accumulator.accept(listOf(token(TranscriptToken.END_MARKER, 100, 100, true)), toMeetingMs)

                val utterance = result.completed.single()
                utterance.startedAtMs shouldBe 0
                utterance.endedAtMs shouldBe 100
            }

            // 비확정은 다음 응답에서 통째로 바뀐다. 저장하면 어느 것도 최종이 아니다.
            it("비확정은 통째로 교체되고 저장에 안 들어간다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("오늘", 0, 400, true))) { it }
                accumulator.accept(listOf(token(" 배포를", 400, 900, false))) { it }

                val result = accumulator.accept(listOf(token(" 배포 일정을", 400, 950, false))) { it }

                // **경계가 밖으로 나간다.** 확정된 「오늘」은 안 바뀌고 뒤만 갈아치워진다 —
                // 예전에는 둘을 이어 붙여 내보내서 화면이 「오늘」까지 옅게 그렸다.
                result.confirmedText shouldBe "오늘"
                result.pendingText shouldBe " 배포 일정을"
                // 이어 붙이면 곧 사람이 읽는 한 문장이다.
                (result.confirmedText + result.pendingText) shouldBe "오늘 배포 일정을"
                checkNotNull(accumulator.drain { it }).text shouldBe "오늘"
            }

            // 이어 붙인 것을 한 번 trimStart 하던 때와 결과가 같아야 한다. 둘 다 털면
            // 어절 경계가 사라져 확정된 마지막 단어에 다음 단어가 붙는다.
            it("첫머리를 쥔 토막만 앞 공백을 턴다") {
                val accumulator = UtteranceAccumulator()

                // 확정이 비어 있으면 비확정이 첫머리다 — 그쪽을 턴다.
                val first = accumulator.accept(listOf(token(" 오늘", 0, 400, false))) { it }
                first.confirmedText shouldBe ""
                first.pendingText shouldBe "오늘"

                // 확정이 생기면 비확정의 앞 공백은 어절 경계다 — 남긴다.
                val second = accumulator.accept(
                    listOf(token(" 오늘", 0, 400, true), token(" 배포는", 400, 900, false)),
                ) { it }
                second.confirmedText shouldBe "오늘"
                second.pendingText shouldBe " 배포는"
                (second.confirmedText + second.pendingText) shouldBe "오늘 배포는"
            }

            it("스트림 원점을 더해 회의 축으로 옮긴다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("이어서", 0, 500, true))) { 600_000 + it }

                val utterance =
                    accumulator.accept(listOf(token(TranscriptToken.END_MARKER, 500, 500, true))) {
                        600_000 + it
                    }.completed.single()
                utterance.startedAtMs shouldBe 600_000
                utterance.endedAtMs shouldBe 600_500
            }

            it("저장할 토큰마다 스트림 시각을 둔 채 제 회의 축 시각을 덧붙인다") {
                val accumulator = UtteranceAccumulator()
                // 스트림 시계 1000ms 앞뒤로 회의 축 원점이 달라진다(캡처 구멍)
                val axis = { ms: Long -> if (ms < 1_000) 600_000 + ms else 900_000 + ms }
                accumulator.accept(
                    listOf(token(" 앞", 100, 400, true).inStream("s1"), token(" 뒤", 1_200, 1_500, true).inStream("s1")),
                    axis,
                )

                val stored = accumulator.accept(listOf(token(TranscriptToken.END_MARKER, 1_500, 1_500, true)), axis)
                    .completed.single().tokensForStorage()

                stored.map {
                    listOf(
                        it.startMs,
                        it.extra[TranscriptToken.MEETING_START_MS],
                        it.extra[TranscriptToken.MEETING_END_MS],
                    )
                } shouldBe
                    listOf(listOf(100L, 600_100L, 600_400L), listOf(1_200L, 901_200L, 901_500L))
                stored.map { it.extra[TranscriptToken.STREAM] } shouldBe listOf("s1", "s1")
            }

            it("다른 부착이 저장한 구간을 뺀 뒤에도 남은 토큰이 제 회의 축 시각을 단다") {
                val accumulator = UtteranceAccumulator()
                val axis = { ms: Long -> 600_000 + ms }
                accumulator.accept(listOf(token(" 앞", 100, 400, true), token(" 뒤", 1_200, 1_500, true)), axis)
                val utterance = accumulator.accept(listOf(token(TranscriptToken.END_MARKER, 1_500, 1_500, true)), axis)
                    .completed.single()

                val kept = requireNotNull(utterance.outside(listOf(600_000L until 601_000L))).tokensForStorage()

                kept.map { it.text to it.extra[TranscriptToken.MEETING_START_MS] } shouldBe listOf(" 뒤" to 601_200L)
            }

            it("빈 발화는 안 낸다") {
                val accumulator = UtteranceAccumulator()

                accumulator.accept(listOf(token(TranscriptToken.END_MARKER, 0, 0, true))) {
                    it
                }.completed.shouldBeEmpty()
            }

            // finalize 는 「여기까지가 끝」이라 남은 확정 토큰이 발화로 나와야 한다.
            it("finalize 표시에서도 남은 것을 낸다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("마지막", 0, 300, true))) { it }

                val result = accumulator.accept(listOf(token(TranscriptToken.FINALIZE_MARKER, 300, 300, true))) { it }

                result.completed.single().text shouldBe "마지막"
            }

            it("한 응답에 확정과 발화 끝이 같이 와도 처리한다") {
                val accumulator = UtteranceAccumulator()

                val result = accumulator.accept(
                    listOf(
                        token("안녕", 0, 300, true),
                        token("하세요", 300, 700, true),
                        token(TranscriptToken.END_MARKER, 700, 700, true),
                    ),
                ) { it }

                result.completed.single().text shouldBe "안녕하세요"
                result.confirmedText shouldBe ""
                result.pendingText shouldBe ""
            }

            // 낼 발화도 없이 비확정만 버리는 것 — 그 말은 어디에도 안 남는다
            it("낼 발화 없이 비확정만 버리면 센다") {
                val acc = UtteranceAccumulator()
                acc.accept(listOf(token("안녕", 0, 400, false))) { it }

                val result = acc.accept(listOf(token("<end>", 400, 400, true))) { it }

                result.completed.shouldBeEmpty()
                result.discardedPartials shouldBe 1
                // 버린 말이 덮은 시간. 회의 축 ms 다 (APP-877)
                result.discardedPartialMs shouldBe 400
            }

            it("버린 비확정의 시간은 스트림 시계를 회의 축으로 옮겨 센다") {
                val acc = UtteranceAccumulator()
                acc.accept(listOf(token("안녕", 100, 500, false), token("하세요", 500, 900, false))) { it + 1_000 }

                val result = acc.accept(listOf(token("<end>", 900, 900, true))) { it + 1_000 }

                result.discardedPartialMs shouldBe 800
            }

            it("발화가 나오면 버린 시간도 0 이다") {
                val acc = UtteranceAccumulator()
                acc.accept(listOf(token("안녕", 0, 400, false))) { it }

                val result = acc.accept(
                    listOf(token("안녕", 0, 400, true), token("<end>", 400, 400, true)),
                ) { it }

                result.discardedPartialMs shouldBe 0
            }

            // **여기가 급소다.** 업체는 비확정을 다음 응답에서 확정으로 다시 보낸다.
            // 그것까지 세면 정상 전이가 전부 유실로 신고되어 신호가 죽는다.
            it("비확정이 확정으로 다시 와서 발화가 나오면 안 센다") {
                val acc = UtteranceAccumulator()
                acc.accept(listOf(token("안녕", 0, 400, false))) { it }

                val result = acc.accept(
                    listOf(token("안녕", 0, 400, true), token("<end>", 400, 400, true)),
                ) { it }

                result.completed.single().text shouldBe "안녕"
                result.discardedPartials shouldBe 0
            }

            it("버릴 비확정이 없으면 0 이다") {
                val acc = UtteranceAccumulator()

                val result = acc.accept(listOf(token("네", 0, 200, true), token("<end>", 200, 200, true))) { it }

                result.discardedPartials shouldBe 0
            }

            // **APP-476 이 여기서 터졌다.** 두 사람이 거의 동시에 말을 맺으면 한 응답에
            // 표시가 둘 온다 — 실제 운영 응답의 모양 그대로다. 발화를 하나만 돌려주던
            // 때는 뒤엣것이 앞엣것을 덮어, 내용을 버리고 맞장구만 남겼다.
            it("한 응답에 발화 끝이 둘이면 발화를 둘 다 낸다") {
                val accumulator = UtteranceAccumulator()

                val result = accumulator.accept(
                    listOf(
                        token("지식 그래프 ", 0, 1_200, true),
                        token("좋네요", 1_200, 2_000, true),
                        token(TranscriptToken.END_MARKER, 2_000, 2_000, true),
                        token("네", 2_100, 2_300, true),
                        token(TranscriptToken.END_MARKER, 2_300, 2_300, true),
                    ),
                ) { it }

                result.completed.map { it.text } shouldBe listOf("지식 그래프 좋네요", "네")
                // 좌표도 각자 제 것을 든다 — 하나로 뭉치면 화자 매핑이 어긋난다
                result.completed.map { it.startedAtMs } shouldBe listOf(0L, 2_100L)
                result.completed.map { it.endedAtMs } shouldBe listOf(2_000L, 2_300L)
                result.confirmedText shouldBe ""
                result.pendingText shouldBe ""
            }

            it("표시가 셋이어도 전부 낸다") {
                val accumulator = UtteranceAccumulator()

                val result = accumulator.accept(
                    listOf(
                        token("하나", 0, 300, true),
                        token(TranscriptToken.END_MARKER, 300, 300, true),
                        token("둘", 400, 700, true),
                        token(TranscriptToken.END_MARKER, 700, 700, true),
                        token("셋", 800, 1_100, true),
                        token(TranscriptToken.END_MARKER, 1_100, 1_100, true),
                    ),
                ) { it }

                result.completed.map { it.text } shouldBe listOf("하나", "둘", "셋")
            }

            // 표시 사이가 비어 있으면 낼 것이 없다. 그 자리를 건너뛰고 나머지는 살아야 한다.
            it("표시가 여럿인데 사이가 비어도 나머지는 낸다") {
                val accumulator = UtteranceAccumulator()

                val result = accumulator.accept(
                    listOf(
                        token("앞말", 0, 300, true),
                        token(TranscriptToken.END_MARKER, 300, 300, true),
                        token(TranscriptToken.END_MARKER, 300, 300, true),
                        token("뒷말", 400, 700, true),
                        token(TranscriptToken.END_MARKER, 700, 700, true),
                    ),
                ) { it }

                result.completed.map { it.text } shouldBe listOf("앞말", "뒷말")
                // 빈 표시에서는 버릴 비확정도 없었다
                result.discardedPartials shouldBe 0
            }

            // 마지막 표시 뒤에 온 토큰은 다음 발화의 시작이다. 화면으로만 나가야 한다.
            it("마지막 표시 뒤의 토큰은 다음 발화로 남는다") {
                val accumulator = UtteranceAccumulator()

                val result = accumulator.accept(
                    listOf(
                        token("앞말", 0, 300, true),
                        token(TranscriptToken.END_MARKER, 300, 300, true),
                        token("네", 400, 600, true),
                        token(TranscriptToken.END_MARKER, 600, 600, true),
                        token("이어서", 700, 900, true),
                        token(" 말하면", 900, 1_200, false),
                    ),
                ) { it }

                result.completed.map { it.text } shouldBe listOf("앞말", "네")
                result.confirmedText shouldBe "이어서"
                result.pendingText shouldBe " 말하면"
                // 아직 표시가 안 왔으니 저장은 안 된다
                checkNotNull(accumulator.drain { it }).text shouldBe "이어서"
            }

            // `pending` 을 루프 밖으로 끌어올리면 같은 비확정을 표시마다 다시 청구한다.
            // **표시 둘이 다 비어야 갈린다** — 뒤엣것이 발화를 내면 청구 분기에 안 닿는다.
            // `take()` 가 partial 을 비우므로 두 번째 표시부터는 0 이어야 맞다.
            it("표시가 여럿이어도 앞 배치의 비확정은 한 번만 센다") {
                val acc = UtteranceAccumulator()
                acc.accept(listOf(token("안녕하세", 0, 400, false))) { it }

                val result = acc.accept(
                    listOf(
                        token(TranscriptToken.END_MARKER, 400, 400, true),
                        token(TranscriptToken.END_MARKER, 400, 400, true),
                        token("뒷말", 500, 700, true),
                        token(TranscriptToken.END_MARKER, 700, 700, true),
                    ),
                ) { it }

                result.completed.map { it.text } shouldBe listOf("뒷말")
                // 둘로 세면 앞 배치 비확정을 표시마다 다시 청구한 것이다
                result.discardedPartials shouldBe 1
            }

            it("스트림이 끝나면 남은 확정 토큰을 버리지 않는다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token("끊기기 직전", 0, 400, true))) { 600_000 + it }

                val utterance = checkNotNull(accumulator.drain { 600_000 + it })
                utterance.text shouldBe "끊기기 직전"
                // **원점을 여기서도 더한다.** 안 더하면 마지막 발화만 회의 맨 앞으로 튄다
                utterance.startedAtMs shouldBe 600_000
                accumulator.drain { 600_000 + it }.shouldBeNull()
            }
        }
        // 부착이 바뀌는 동안 두 server 가 같은 소리를 전사한다. 먼저 저장된 쪽이 이기고 뒤엣것은 겹친 말만 뺀다
        describe("이미 저장된 구간을 빼면") {
            fun utterance(): UtteranceAccumulator.Utterance {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(
                    listOf(token("하나", 0, 400, true), token(" 둘", 400, 800, true), token(" 셋", 800, 1_200, true)),
                ) { 60_000 + it }
                return accumulator.accept(listOf(token(TranscriptToken.END_MARKER, 1_200, 1_200, true))) { 60_000 + it }
                    .completed.single()
            }

            it("앞이 겹치면 뒤의 말만 남기고 시작을 옮긴다") {
                val kept = utterance().outside(listOf(59_000L until 60_800L)).shouldNotBeNull()

                kept.text shouldBe "셋"
                kept.startedAtMs shouldBe 60_800
                kept.endedAtMs shouldBe 61_200
                kept.tokens.map { it.text } shouldBe listOf(" 셋")
            }

            it("뒤가 겹치면 앞의 말만 남기고 끝을 당긴다") {
                val kept = utterance().outside(listOf(60_700L until 65_000L)).shouldNotBeNull()

                kept.text shouldBe "하나 둘"
                kept.startedAtMs shouldBe 60_000
                kept.endedAtMs shouldBe 60_800
            }

            it("전부 겹치면 낼 것이 없다") {
                utterance().outside(listOf(60_000L until 61_200L)).shouldBeNull()
            }

            it("안 겹치면 그대로다") {
                val original = utterance()

                original.outside(listOf(50_000L until 60_000L)) shouldBe original
            }

            // astra 적대 리뷰(APP-728 6회차) P1. 가운데까지 보면 다른 스트림이 반대로 밀어 찍은 다른 어절까지 뺀다. 같은 말인지 모르는
            // 자리에서는 두 번 남는 쪽이 사라지는 쪽보다 낫다
            it("어절의 시작이 먼저 저장된 구간 밖이면 가운데가 들어도 남긴다") {
                val kept = utterance().outside(listOf(60_150L until 60_450L)).shouldNotBeNull()

                kept.text shouldBe "하나 셋"
            }
        }

        // APP-728 두 스트림 겹치기. 옛 스트림이 `<end>` 없이 상한에 닿으면 확정된 말의 마지막 어절 앞에서 자른다 —
        // 그 어절이 끝났는지 모르므로 새 스트림이 다시 적는다
        describe("마지막 어절 앞에서 자르면") {
            it("그 앞 확정 토큰을 발화로 내고 어절 시작을 자른 자리로 돌려주고 비운다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(
                    listOf(
                        token(" 오늘", 0, 300, true),
                        token(" 회의", 400, 600, true),
                        token("는", 600, 700, true),
                        token(" 다", 800, 900, false),
                    ),
                ) { 10_000 + it }

                val (utterance, cutMs) = accumulator.cutBeforeLastWord({ 10_000 + it }, notBeforeMs = 0)

                utterance.shouldNotBeNull().text shouldBe "오늘"
                cutMs shouldBe 10_400
                accumulator.accept(emptyList()) { it }.confirmedText shouldBe ""
            }

            it("어절이 하나뿐이면 발화 없이 그 어절 시작에서 자른다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token(" 오늘", 200, 300, true))) { it }

                val (utterance, cutMs) = accumulator.cutBeforeLastWord({ it }, notBeforeMs = 0)

                utterance.shouldBeNull()
                cutMs shouldBe 200
            }

            // codex 적대 리뷰(APP-728 3회차) P1. 새 스트림은 겹치기 시작부터 듣는다. 그 앞 어절 앞에서 자르면 아무도 안 적는다
            it("마지막 어절이 주어진 자리보다 앞이면 다 내고 그 끝에서 자른다") {
                val accumulator = UtteranceAccumulator()
                accumulator.accept(listOf(token(" 오늘", 0, 300, true), token(" 회의는", 400, 700, true))) { it }

                val (utterance, cutMs) = accumulator.cutBeforeLastWord({ it }, notBeforeMs = 1_000)

                utterance.shouldNotBeNull().text shouldBe "오늘 회의는"
                cutMs shouldBe 700
            }

            it("확정된 말이 없으면 자를 자리도 없다") {
                val (utterance, cutMs) = UtteranceAccumulator().cutBeforeLastWord({ it }, notBeforeMs = 0)

                utterance.shouldBeNull()
                cutMs.shouldBeNull()
            }
        }

        describe("길이 상한이 있는 발화 누적기는") {
            val cap = 10_000L

            // 어절마다 400ms 말하고 100ms 쉰다. 숨 쉴 틈 없이 이어 말해 업체가 발화 끝을 안 주는 구간과 같다
            fun speech(count: Int, from: Int = 0, shiftMs: Long = 0, text: (Int) -> String = { " 말$it" }) =
                (from until from + count).map { i ->
                    token(text(i), i * 500L + shiftMs, i * 500L + shiftMs + 400, true)
                }

            fun UtteranceAccumulator.feedOneByOne(tokens: List<TranscriptToken>) =
                tokens.flatMap { accept(listOf(it)) { ms -> ms }.completed }

            fun spokenAs(tokens: List<TranscriptToken>) = tokens.joinToString("") { it.text }.trim()

            it("상한 안이면 쪼개지 않는다") {
                val accumulator = UtteranceAccumulator(cap)

                accumulator.feedOneByOne(speech(19)).shouldBeEmpty()
            }

            it("상한이 0이면 끈다") {
                val accumulator = UtteranceAccumulator(0)

                accumulator.feedOneByOne(speech(120)).shouldBeEmpty()
            }

            // 유실도 중복도 없이 이어져야 배포 때 이음매와 화면의 글이 어긋나지 않는다
            it("한 어절씩 받아도 모든 조각이 상한 안이고 글자가 하나도 안 빠지고 안 겹친다") {
                val accumulator = UtteranceAccumulator(cap)
                val tokens = speech(120)

                val pieces = accumulator.feedOneByOne(tokens)
                val rest = checkNotNull(accumulator.drain { it })

                (pieces.size >= 5) shouldBe true
                (pieces + rest).joinToString(" ") { it.text } shouldBe spokenAs(tokens)
                pieces.forEach {
                    (it.endedAtMs - it.startedAtMs <= cap) shouldBe true
                    it.cutByLength shouldBe true
                    it.tokens.size shouldBe it.spans.size
                }
                (pieces + rest).zipWithNext().forEach { (a, b) -> (a.endedAtMs <= b.startedAtMs) shouldBe true }
                rest.cutByLength shouldBe false
            }

            it("쉼이 가장 긴 자리에서 자른다") {
                val accumulator = UtteranceAccumulator(cap)
                // 말12 와 말13 사이에 1.5초 쉰다
                val tokens = speech(13) + speech(5, from = 13, shiftMs = 1_500)

                val piece = accumulator.feedOneByOne(tokens).single()

                piece.text shouldBe spokenAs(speech(13))
                accumulator.accept(emptyList()) { it }.confirmedText shouldBe spokenAs(speech(5, from = 13))
            }

            it("문장부호로 끝난 어절 뒤를 더 긴 쉼보다 먼저 고른다") {
                val accumulator = UtteranceAccumulator(cap)
                val tokens = speech(16, text = { if (it == 11) " 말11." else " 말$it" }) +
                    speech(2, from = 16, shiftMs = 1_500)

                val piece = accumulator.feedOneByOne(tokens).single()

                piece.text shouldBe spokenAs(speech(12, text = { if (it == 11) " 말11." else " 말$it" }))
            }

            // 배포 때 쥐고 있던 토큰을 풀면 상한을 넘는 확정과 끝 표시가 한 번에 온다
            it("상한을 넘는 확정과 끝 표시가 한 응답에 오면 끝 표시 전에 먼저 쪼갠다") {
                val accumulator = UtteranceAccumulator(cap)
                val tokens = speech(60)

                val completed = accumulator.accept(tokens + token(TranscriptToken.END_MARKER, 29_900, 29_900, true)) {
                    it
                }
                    .completed

                completed.size shouldBe 3
                completed.map { it.cutByLength } shouldBe listOf(true, true, false)
                completed.forEach { (it.endedAtMs - it.startedAtMs <= cap) shouldBe true }
                completed.joinToString(" ") { it.text } shouldBe spokenAs(tokens)
            }

            it("쪼갠 뒤에도 확정 전 말은 그대로 남는다") {
                val accumulator = UtteranceAccumulator(cap)

                val result = accumulator.accept(speech(21) + token(" 비확정", 10_400, 10_800, false)) { it }

                result.completed.size shouldBe 1
                result.confirmedText shouldBe "말20"
                result.pendingText shouldBe " 비확정"
                result.discardedPartials shouldBe 0
            }

            it("발화 끝 표시로 닫은 발화는 길이로 자른 것이 아니다") {
                val accumulator = UtteranceAccumulator(cap)

                val result = accumulator.accept(speech(2) + token(TranscriptToken.END_MARKER, 900, 900, true)) { it }

                result.completed.single().cutByLength shouldBe false
            }

            // 배포 때 옛 스트림이 상한에서 자르는 경로. 쪼갠 뒤 남은 확정만 보고 마지막 어절 앞에서 자른다
            it("쪼갠 뒤 마지막 어절 앞에서 자르면 앞서 쪼갠 조각과 이어 붙여 하나도 안 빠진다") {
                val accumulator = UtteranceAccumulator(cap)
                val tokens = speech(30)

                val pieces = accumulator.feedOneByOne(tokens)
                val (rest, cutMs) = accumulator.cutBeforeLastWord({ it }, notBeforeMs = 0)

                cutMs shouldBe 29 * 500L
                (pieces.map { it.text } + rest.shouldNotBeNull().text + "말29").joinToString(" ") shouldBe
                    spokenAs(tokens)
            }

            it("공백 없는 말이어도 상한을 지킨다") {
                val accumulator = UtteranceAccumulator(cap)
                val tokens = speech(60, text = { "음$it" })

                val pieces = accumulator.feedOneByOne(tokens)
                val rest = checkNotNull(accumulator.drain { it })

                pieces.forEach { (it.endedAtMs - it.startedAtMs <= cap) shouldBe true }
                (pieces + rest).joinToString("") { it.text } shouldBe spokenAs(tokens)
            }

            it("토큰이 하나뿐이면 자를 자리가 없어 그대로 둔다") {
                val accumulator = UtteranceAccumulator(cap)

                val result = accumulator.accept(listOf(token(" 길다", 0, 15_000, true))) { it }

                result.completed.shouldBeEmpty()
                result.confirmedText shouldBe "길다"
            }

            // codex 적대 리뷰(APP-1017) P1. 저장할 때 먼저 저장된 구간 안에서 시작하는 토큰은 다른 부착의 중복으로 지워진다
            it("토큰 시각이 이웃과 겹쳐도 앞 조각의 끝이 뒤 조각의 시작을 넘지 않는다") {
                val accumulator = UtteranceAccumulator(cap)
                // 모든 토큰이 다음 토큰과 100ms 겹친다
                val tokens = (0 until 120).map { i -> token(" 말$i", i * 500L, i * 500L + 600, true) }

                val pieces = accumulator.feedOneByOne(tokens)
                val rest = checkNotNull(accumulator.drain { it })

                (pieces.size >= 5) shouldBe true
                (pieces + rest).zipWithNext().forEach { (a, b) -> (a.endedAtMs <= b.startedAtMs) shouldBe true }
                // 겹친 구간이 어느 쪽에서도 안 지워지게 하려고 끝만 자르므로 글자는 그대로다
                (pieces + rest).joinToString(" ") { it.text } shouldBe spokenAs(tokens)
            }

            // codex 적대 리뷰(APP-1017) P1. 폴백이 저장된 행만 보고 이음매를 정하므로 행에 표시가 남아야 한다
            it("쪼갠 조각의 마지막 토큰에만 길이로 자른 표시가 남는다") {
                val accumulator = UtteranceAccumulator(cap)
                val tokens = speech(60)

                val pieces = accumulator.feedOneByOne(tokens)
                val rest = checkNotNull(accumulator.drain { it })

                pieces.forEach { piece ->
                    piece.tokens.last().extra.containsKey(TranscriptToken.CUT_BY_LENGTH) shouldBe true
                    piece.tokens.dropLast(1).none { it.extra.containsKey(TranscriptToken.CUT_BY_LENGTH) } shouldBe true
                }
                rest.tokens.none { it.extra.containsKey(TranscriptToken.CUT_BY_LENGTH) } shouldBe true
            }

            // codex 적대 리뷰(APP-1017) P2. 첫 토큰이 상한보다 길면 뒤의 말이 영영 안 쪼개지던 결함
            it("상한보다 긴 첫 토큰이 있어도 뒤의 말은 계속 쪼갠다") {
                val accumulator = UtteranceAccumulator(cap)
                accumulator.accept(listOf(token(" 길다", 0, 30_000, true))) { it }

                val pieces = accumulator.feedOneByOne(
                    (0 until 120).map { i -> token(" 말$i", 30_000 + i * 500L, 30_000 + i * 500L + 400, true) },
                )

                // 긴 토큰 하나 + 20어절씩 다섯 번 이상
                (pieces.size >= 6) shouldBe true
                pieces.drop(1).forEach { (it.endedAtMs - it.startedAtMs <= cap) shouldBe true }
                accumulator.drain { it }.shouldNotBeNull()
            }

            // codex 적대 리뷰 2회차 P2. 저장할 때 마지막 토큰이 중복으로 빠지면 표시도 같이 사라져 폴백이 발화 끝으로 봤다
            it("마지막 토큰이 중복으로 빠져도 길이로 자른 표시가 남은 마지막 토큰에 있다") {
                val accumulator = UtteranceAccumulator(cap)
                val piece = accumulator.feedOneByOne(speech(30)).first()

                // 마지막 어절(말19)이 먼저 저장된 구간 안에서 시작한다고 보고 뺀다
                val kept = checkNotNull(piece.outside(listOf(9_500L..10_000L)))

                kept.cutByLength shouldBe true
                kept.tokens.last().text shouldBe " 말18"
                kept.tokens.last().extra.containsKey(TranscriptToken.CUT_BY_LENGTH) shouldBe true
            }
        }
    })
