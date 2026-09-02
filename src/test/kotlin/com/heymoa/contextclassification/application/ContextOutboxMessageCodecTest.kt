@file:Suppress("ktlint:standard:max-line-length")

package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.contextclassification.application.dto.ContextCandidateDelivery
import com.heymoa.contextclassification.application.dto.ContextClassificationBatchDelivery
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import java.time.Instant

class ContextOutboxMessageCodecTest :
    DescribeSpec({
        val codec = ContextOutboxMessageCodec(strictMapper())
        val occurredAt = Instant.parse("2026-08-25T00:00:00Z")
        val mapper = strictMapper()

        describe("operation") {
            it("일반 operation을 changeOrdinal 0 하나로 해석한다") {
                val decoded = codec.decode(operationRow(operationPayload(), occurredAt)) as ContextCandidateDelivery
                decoded.changes shouldHaveSize 1
                decoded.changes.single().changeOrdinal shouldBe 0
                decoded.changes.single().operation.name shouldBe "CREATE"
                decoded.changes.single().evidenceLinks.single().segmentId shouldBe "0HZX2K7M9Q4AK"
            }

            it("깨진 JSON만 거절한다 — 중복 key와 trailing token") {
                val duplicate = operationPayload().replaceFirst(
                    "\"operation\":\"CREATE\"",
                    "\"operation\":\"CREATE\",\"operation\":\"CREATE\"",
                )
                shouldThrow<OutboxDecodeException> { codec.decode(operationRow(duplicate, occurredAt)) }
                shouldThrow<OutboxDecodeException> {
                    codec.decode(operationRow(operationPayload() + " {}", occurredAt))
                }
            }

            it("필요한 필드가 없으면 거절한다") {
                val root = mapper.readTree(operationPayload()) as ObjectNode
                root.remove("toRevision")
                shouldThrow<OutboxDecodeException> {
                    codec.decode(operationRow(mapper.writeValueAsString(root), occurredAt))
                }
            }

            it("모르는 필드와 옛 모양의 필드는 버리고 해석한다") {
                // 계약 어휘가 바뀌면 옛 행이 남는다. 읽는 쪽이 아는 필드만 읽어야 그 행이 격리되지 않는다.
                val root = mapper.readTree(operationPayload()) as ObjectNode
                root.put("unknownTopLevel", "x")
                (root.get("toRevision") as ObjectNode).put("origin", "HUMAN")
                (root.get("toRevision") as ObjectNode).remove("workspaceId")
                (root.get("evidenceLinks").first() as ObjectNode).remove("renderedTextHash")
                root.remove("contextAnchorLinks")
                val decoded = codec.decode(
                    operationRow(mapper.writeValueAsString(root), occurredAt),
                ) as ContextCandidateDelivery
                decoded.changes.single().evidenceLinks shouldHaveSize 1
            }

            it("AMEND CORRECT RETRACT은 toRevision을 그대로 전달한다") {
                listOf("AMEND", "CORRECT", "RETRACT").forEach { operation ->
                    val root = revisionOperationPayload(mapper, operation)
                    val decoded = codec.decode(
                        operationRow(mapper.writeValueAsString(root), occurredAt),
                    ) as ContextCandidateDelivery
                    decoded.changes.single().revision shouldBe 2
                    decoded.changes.single().operation.name shouldBe operation
                }
            }

            it("RESOLVE question과 result를 같은 eventId의 ordinal 순서로 해석한다") {
                val decoded = codec.decode(
                    operationRow(mapper.writeValueAsString(resolvePayload(mapper)), occurredAt),
                ) as ContextCandidateDelivery
                decoded.changes.map { it.changeOrdinal } shouldBe listOf(0, 1)
                decoded.changes.map { it.operation.name } shouldBe listOf("RESOLVE", "RESOLVE")
                decoded.changes[1].resolvesCandidateId shouldBe decoded.changes[0].candidateId
            }
        }

        describe("batch") {
            it("range를 해석하고 identity는 행에서 가져온다") {
                val decoded = codec.decode(batchRow(batchPayload(), occurredAt)) as ContextClassificationBatchDelivery
                decoded.range.runKey shouldBe "0J00000000RN1"
                decoded.range.fromSequence shouldBe 1
                decoded.range.toEndedAtMs shouldBe 200
                decoded.range.appliedAt shouldBe occurredAt
            }
        }
    })
