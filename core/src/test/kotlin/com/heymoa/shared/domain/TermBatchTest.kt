package com.heymoa.shared.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class TermBatchTest :
    DescribeSpec({
        fun plan(raw: List<String>, existing: Set<String> = emptySet(), capacity: Int = 10) =
            TermBatch.plan(raw, { it in existing }, capacity)

        describe("일괄 추가를 가르면") {
            it("새 용어는 정리한 표기로 입력 순서대로 받는다") {
                plan(listOf(" Kafka ", "k8s\n")).fresh shouldBe listOf("Kafka", "k8s")
            }

            it("대소문자만 다른 입력 안 중복은 첫 번째만 본다") {
                val plan = plan(listOf("Kafka", "KAFKA", "kafka"))
                plan.fresh shouldBe listOf("Kafka")
                plan.rejected shouldBe emptyList()
            }

            it("이미 있는 용어는 existing 에 모으고 한도를 쓰지 않는다") {
                val plan = plan(listOf("Kafka", "새것"), existing = setOf("kafka"), capacity = 1)
                plan.existingKeys shouldBe listOf("kafka")
                plan.fresh shouldBe listOf("새것")
            }

            it("빈 입력과 40자 초과는 항목마다 거절하고 나머지는 받는다") {
                val plan = plan(listOf("  ", "가".repeat(41), "가".repeat(40)))
                plan.rejected shouldBe listOf(
                    RejectedTerm("", TermRejectReason.BLANK),
                    RejectedTerm("가".repeat(40), TermRejectReason.TOO_LONG),
                )
                plan.fresh shouldBe listOf("가".repeat(40))
            }

            it("한도를 채우면 뒤의 새 용어는 LIMIT 으로 돌려준다") {
                val plan = plan(listOf("A", "B", "C"), capacity = 1)
                plan.rejected shouldBe listOf(
                    RejectedTerm("B", TermRejectReason.LIMIT),
                    RejectedTerm("C", TermRejectReason.LIMIT),
                )
                plan.fresh shouldBe listOf("A")
            }

            it("한도가 0이면 새 용어는 전부 LIMIT 이다") {
                plan(listOf("A", "B"), capacity = 0).rejected.map { it.reason } shouldBe
                    listOf(TermRejectReason.LIMIT, TermRejectReason.LIMIT)
            }
        }
    })
