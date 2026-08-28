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
        fun rejected(root: ObjectNode) {
            shouldThrow<OutboxDecodeException> {
                codec.decode(operationRow(mapper.writeValueAsString(root), occurredAt))
            }
        }

        describe("operation v2") {
            it("일반 operation을 changeOrdinal 0 하나로 해석한다") {
                val decoded = codec.decode(operationRow(operationPayload(), occurredAt)) as ContextCandidateDelivery

                decoded.changes shouldHaveSize 1
                decoded.changes.single().changeOrdinal shouldBe 0
                decoded.changes.single().operation.name shouldBe "CREATE"
            }

            it("중복 key와 trailing token을 거절한다") {
                val duplicate = operationPayload().replaceFirst(
                    "\"operation\":\"CREATE\"",
                    "\"operation\":\"CREATE\",\"operation\":\"CREATE\"",
                )
                shouldThrow<OutboxDecodeException> { codec.decode(operationRow(duplicate, occurredAt)) }
                shouldThrow<OutboxDecodeException> {
                    codec.decode(operationRow(operationPayload() + " {}", occurredAt))
                }
            }

            it("row와 payload identity가 다르면 닫힌 오류만 낸다") {
                val error = shouldThrow<OutboxDecodeException> {
                    codec.decode(operationRow(operationPayload().replace(EVENT_ID, "0HZX2K7M9Q4AC"), occurredAt))
                }
                error.message shouldBe "operation outbox identity가 일치하지 않습니다"
            }

            it("CREATE의 fromRevision과 provenance shape를 fail closed한다") {
                val withFrom = operationPayload().replace("\"fromRevision\":null", "\"fromRevision\":{}")
                val badAnchors = operationPayload().replace("\"contextAnchorLinks\":[]", "\"contextAnchorLinks\":{}")
                shouldThrow<OutboxDecodeException> { codec.decode(operationRow(withFrom, occurredAt)) }
                shouldThrow<OutboxDecodeException> { codec.decode(operationRow(badAnchors, occurredAt)) }
            }

            it("AMEND CORRECT RETRACT의 fromRevision은 이전 sourceRunKey를 보존한다") {
                val mapper = strictMapper()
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
                val mapper = strictMapper()
                val decoded = codec.decode(
                    operationRow(mapper.writeValueAsString(resolvePayload(mapper)), occurredAt),
                ) as ContextCandidateDelivery

                decoded.changes.map { it.changeOrdinal } shouldBe listOf(0, 1)
                decoded.changes.map { it.operation.name } shouldBe listOf("RESOLVE", "RESOLVE")
                decoded.changes[1].resolvesCandidateId shouldBe decoded.changes[0].candidateId
            }

            it("evidence sequence 하한과 동일 revision 중복을 거절한다") {
                val zeroSequence = operationPayload().replace("\"sequence\":1", "\"sequence\":0")
                val duplicateLink = operationPayload().replace(
                    "\"contextAnchorLinks\":[]",
                    "\"contextAnchorLinks\":[]",
                ).replace("}],\"contextAnchorLinks\"", "},${operationPayloadEvidence()}],\"contextAnchorLinks\"")
                shouldThrow<OutboxDecodeException> { codec.decode(operationRow(zeroSequence, occurredAt)) }
                shouldThrow<OutboxDecodeException> { codec.decode(operationRow(duplicateLink, occurredAt)) }
            }

            it("root와 revision scope 및 producer 고정값을 exact 검증한다") {
                listOf<(ObjectNode) -> Unit>(
                    { it.put("workspaceId", "not-a-tsid") },
                    { (it.get("toRevision") as ObjectNode).put("workspaceId", "0HZX2K7M9Q4AZ") },
                    { (it.get("toRevision") as ObjectNode).put("projectId", "0HZX2K7M9Q4AZ") },
                    { (it.get("toRevision") as ObjectNode).put("origin", "HUMAN") },
                    { (it.get("toRevision") as ObjectNode).put("actorType", "SYSTEM") },
                    { (it.get("toRevision") as ObjectNode).put("actorId", "0HZX2K7M9Q4AZ") },
                    { (it.get("toRevision") as ObjectNode).put("revisionSource", "POSTPROCESS") },
                    { (it.get("toRevision") as ObjectNode).put("createdAt", "invalid") },
                ).forEach { mutate ->
                    val root = mapper.readTree(operationPayload()) as ObjectNode
                    mutate(root)
                    rejected(root)
                }
            }

            it("evidence immutable provenance 전체를 검증한다") {
                listOf<(ObjectNode) -> Unit>(
                    { evidence(it).put("evidenceLinkId", "bad") },
                    { evidence(it).put("source", "WINDOW") },
                    { evidence(it).put("line", 0) },
                    { evidence(it).put("startOffset", -1) },
                    { evidence(it).put("endOffset", 0) },
                    { evidence(it).put("renderedTextHash", "ABC") },
                    { evidence(it).put("sequence", 2) },
                ).forEach { mutate ->
                    val root = mapper.readTree(operationPayload()) as ObjectNode
                    mutate(root)
                    rejected(root)
                }
            }

            it("REFERENCES는 WINDOW와 BATCH를 허용하고 SUPPORTS WINDOW는 거절한다") {
                listOf("WINDOW", "BATCH").forEach { source ->
                    val root = mapper.readTree(operationPayload()) as ObjectNode
                    val reference = evidence(root).deepCopy()
                    reference.put("evidenceLinkId", if (source == "WINDOW") "0HZX2K7M9Q4AQ" else "0HZX2K7M9Q4AR")
                    reference.put("role", "REFERENCES")
                    reference.put("source", source)
                    (root.get("evidenceLinks") as com.fasterxml.jackson.databind.node.ArrayNode).add(reference)
                    codec.decode(operationRow(mapper.writeValueAsString(root), occurredAt))
                }
                val supportsWindow = mapper.readTree(operationPayload()) as ObjectNode
                evidence(supportsWindow).put("source", "WINDOW")
                rejected(supportsWindow)
            }

            it("operation별 revision transition 모순을 거절한다") {
                val createRevisionTwo = mapper.readTree(operationPayload()) as ObjectNode
                (createRevisionTwo.get("toRevision") as ObjectNode).put("revision", 2)
                rejected(createRevisionTwo)

                val amendKind = revisionOperationPayload(mapper, "AMEND")
                (amendKind.get("toRevision") as ObjectNode).put("kind", "ACTION_ITEM")
                rejected(amendKind)

                val amendCount = revisionOperationPayload(mapper, "CORRECT")
                (amendCount.get("toRevision") as ObjectNode).put("aiSemanticRevisionCount", 0)
                rejected(amendCount)

                val retractContent = revisionOperationPayload(mapper, "RETRACT")
                (retractContent.get("toRevision") as ObjectNode).put("content", "변경")
                rejected(retractContent)

                val resolveResultCount = resolvePayload(mapper)
                resultRevision(resolveResultCount).put("aiSemanticRevisionCount", 1)
                rejected(resolveResultCount)
            }

            it("operation별 evidence role과 createdSequence 불변식을 검증한다") {
                val createWithoutSupports = mapper.readTree(operationPayload()) as ObjectNode
                evidence(createWithoutSupports).put("role", "REFERENCES")
                rejected(createWithoutSupports)

                val amendForbidden = revisionOperationPayload(mapper, "AMEND")
                evidence(amendForbidden).put("role", "REFUTES")
                rejected(amendForbidden)

                val correctMissingRefutes = revisionOperationPayload(mapper, "CORRECT")
                (correctMissingRefutes.get("evidenceLinks") as com.fasterxml.jackson.databind.node.ArrayNode).remove(1)
                rejected(correctMissingRefutes)

                val retractForbidden = revisionOperationPayload(mapper, "RETRACT")
                evidence(retractForbidden).put("role", "SUPPORTS")
                rejected(retractForbidden)

                val resultWithoutSupports = resolvePayload(mapper)
                resultWithoutSupports.get("resolution").get("results").first().get("evidenceLinks").first()
                    .let { it as ObjectNode }.put("role", "REFERENCES")
                rejected(resultWithoutSupports)

                val wrongCreatedSequence = mapper.readTree(operationPayload()) as ObjectNode
                (wrongCreatedSequence.get("toRevision") as ObjectNode).put("lastEvidenceSequence", 2)
                evidence(wrongCreatedSequence).put("sequence", 2)
                rejected(wrongCreatedSequence)

                val wrongResultCreatedSequence = resolvePayload(mapper)
                resultRevision(wrongResultCreatedSequence).put("lastEvidenceSequence", 2)
                wrongResultCreatedSequence.get("resolution").get("results").first().get("evidenceLinks").first()
                    .let { it as ObjectNode }.put("sequence", 2)
                rejected(wrongResultCreatedSequence)

                val questionLastEvidenceChanged = resolvePayload(mapper)
                val changedQuestion = questionLastEvidenceChanged.get("toRevision") as ObjectNode
                changedQuestion.put("lastEvidenceSequence", 2)
                (questionLastEvidenceChanged.get("resolution").get("question") as ObjectNode)
                    .put("lastEvidenceSequence", 2)
                rejected(questionLastEvidenceChanged)
            }

            it("범위 밖 arbitrary precision integer와 outputOrdinal을 거절한다") {
                val huge = mapper.readTree(operationPayload()) as ObjectNode
                (huge.get("operationEvent") as ObjectNode).put(
                    "outputOrdinal",
                    java.math.BigInteger("18446744073709551616"),
                )
                rejected(huge)

                val tooLarge = mapper.readTree(operationPayload()) as ObjectNode
                (tooLarge.get("operationEvent") as ObjectNode).put("outputOrdinal", 7)
                rejected(tooLarge)
            }

            it("content를 Unicode code point 1에서 500까지 허용한다") {
                val boundary = mapper.readTree(operationPayload()) as ObjectNode
                (boundary.get("toRevision") as ObjectNode).put("content", "😀".repeat(500))
                codec.decode(operationRow(mapper.writeValueAsString(boundary), occurredAt))

                listOf("", "😀".repeat(501)).forEach { content ->
                    val root = mapper.readTree(operationPayload()) as ObjectNode
                    (root.get("toRevision") as ObjectNode).put("content", content)
                    rejected(root)
                }
            }
        }

        describe("batch v1") {
            it("successful range를 exact하게 해석한다") {
                val decoded = codec.decode(batchRow(batchPayload(), occurredAt)) as ContextClassificationBatchDelivery

                decoded.range.runKey shouldBe "0J00000000RN1"
                decoded.range.fromSequence shouldBe 1
                decoded.range.toEndedAtMs shouldBe 200
            }
        }
    })
