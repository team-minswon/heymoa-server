package com.heymoa.transcription.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe
import java.time.Duration

class HandoverReceiverTest :
    DescribeSpec({
        describe("자른 자리를 기다리기를 거두는 때는") {
            data class Row(
                val name: String,
                val uncut: Boolean,
                val fromStalledMs: Long?,
                val pastDeadline: Boolean,
                val verdict: HoldVerdict,
            ) {
                override fun toString() = name
            }
            val stall = Duration.ofSeconds(3)

            withData(
                Row("옛 서버가 살아 있다고 적는 동안은 느려도 기다린다", true, 20, false, HoldVerdict(expired = false, fromDead = false)),
                Row("옛 서버가 멈춤 폭 넘게 안 적으면 시한 전에도 거둔다", true, 3_001, false, HoldVerdict(expired = true, fromDead = true)),
                Row("멈춤 폭과 같으면 아직 산 것으로 본다", true, 3_000, false, HoldVerdict(expired = false, fromDead = false)),
                Row("시한이 지나면 거둔다", true, null, true, HoldVerdict(expired = true, fromDead = false)),
                Row("시한과 멈춤이 겹치면 멈춤으로 센다", true, 5_000, true, HoldVerdict(expired = true, fromDead = true)),
                Row("자른 자리를 알면 시한이 지나도 거두지 않는다", false, null, true, HoldVerdict(expired = false, fromDead = false)),
            ) { row -> holdVerdict(row.uncut, row.fromStalledMs, stall, row.pastDeadline) shouldBe row.verdict }
        }

        describe("든 것을 억지로 잇는 때는") {
            data class Row(
                val name: String,
                val cutKnown: Boolean,
                val expired: Boolean,
                val streamOver: Boolean,
                val overdue: Boolean,
                val force: Boolean,
            ) {
                override fun toString() = name
            }

            withData(
                Row("자른 자리를 모르면 거둘 때만", false, true, false, false, true),
                Row("자른 자리를 모르면 스트림이 끝나도 기다린다", false, false, true, true, false),
                Row("자른 자리를 알면 스트림이 끝났을 때", true, false, true, false, true),
                Row("자른 자리를 알면 확정을 기다리는 상한이 지났을 때", true, false, false, true, true),
                Row("자른 자리를 알고 아직 상한 안이면 새 스트림의 확정을 기다린다", true, false, false, false, false),
            ) { row -> forceRelease(row.cutKnown, row.expired, row.streamOver, row.overdue) shouldBe row.force }
        }
    })
