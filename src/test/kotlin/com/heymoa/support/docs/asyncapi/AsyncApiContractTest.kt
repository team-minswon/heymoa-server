package com.heymoa.support.docs.asyncapi

import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class AsyncApiContractTest {
    private val objectMapper = jacksonObjectMapper()
    private val contract = AsyncApiContract.load()

    @Test
    fun `local ref의 nested required와 additionalProperties를 재귀 검증한다`() {
        val missing = candidateExample().also { candidate(it).remove("operation") }
        val unknown = candidateExample().also { candidate(it).put("unknown", true) }
        val missingEvidenceField = candidateExample().also {
            candidate(it).withArray("citations").first().let { evidence ->
                (evidence as ObjectNode).remove("endedAtMs")
            }
        }

        assertInvalid("ProposalChanged", missing)
        assertInvalid("ProposalChanged", unknown)
        assertInvalid("ProposalChanged", missingEvidenceField)
    }

    @Test
    fun `nested enum pattern range와 oneOf를 재귀 검증한다`() {
        val invalidType = candidateExample().also { it.put("type", "context.proposal.invalid") }
        val invalidEventId = candidateExample().also { it.put("eventId", "invalid") }
        val invalidOrdinal = candidateExample().also { it.put("changeOrdinal", 4) }
        val invalidNullable = candidateExample().also { candidate(it).putNull("content") }
        val invalidStatusMatrix = candidateExample().also {
            candidate(it).put("status", "OPEN").put("closeReason", "RETRACTED")
        }
        val invalidEvidenceRole = candidateExample().also {
            (candidate(it).withArray("citations").first() as ObjectNode).put("role", "UNKNOWN")
        }

        assertInvalid("ProposalChanged", invalidType)
        assertInvalid("ProposalChanged", invalidEventId)
        assertInvalid("ProposalChanged", invalidOrdinal)
        assertInvalid("ProposalChanged", invalidNullable)
        assertInvalid("ProposalChanged", invalidStatusMatrix)
        assertInvalid("ProposalChanged", invalidEvidenceRole)
    }

    @Test
    fun `문자열 길이는 Unicode code point로 세고 timestamp는 UTC millisecond만 허용한다`() {
        val supplementaryBoundary = candidateExample().also {
            candidate(it).put("content", "😀".repeat(500))
        }
        val emptyContent = candidateExample().also { candidate(it).put("content", "") }
        val tooLongSupplementaryContent = candidateExample().also {
            candidate(it).put("content", "😀".repeat(501))
        }
        val offsetTimestamp = candidateExample().also {
            it.put("occurredAt", "2026-08-25T01:02:03.456+00:00")
        }
        val twoDigitMillis = candidateExample().also {
            it.put("occurredAt", "2026-08-25T01:02:03.45Z")
        }
        val wrongArrayItemType = candidateExample().also {
            candidate(it).withArray("citations").removeAll().add("not-an-object")
        }

        contract.assertJsonMessage(
            "ProposalChanged",
            objectMapper.writeValueAsString(supplementaryBoundary),
        )
        assertInvalid("ProposalChanged", emptyContent)
        assertInvalid("ProposalChanged", tooLongSupplementaryContent)
        assertInvalid("ProposalChanged", offsetTimestamp)
        assertInvalid("ProposalChanged", twoDigitMillis)
        assertInvalid("ProposalChanged", wrongArrayItemType)
    }

    @Test
    fun `proposal 상태 oneOf 세 분기를 모두 허용한다`() {
        val open = candidateExample()
        val retracted = candidateExample().also {
            candidate(it)
                .put("status", "CLOSED")
                .put("closeReason", "RETRACTED")
                .putNull("resolvesProposalId")
        }
        val resolvedQuestion = candidateExample().also {
            candidate(it)
                .put("kind", "QUESTION")
                .put("status", "CLOSED")
                .put("closeReason", "RESOLVED")
                .putNull("resolvesProposalId")
        }

        listOf(open, retracted, resolvedQuestion).forEach {
            contract.assertJsonMessage("ProposalChanged", objectMapper.writeValueAsString(it))
        }
    }

    @Test
    fun `batch range의 nested enum range와 additionalProperties를 검증한다`() {
        val invalidStatus = batchExample().also {
            it.withObject("range").put("applyStatus", "REJECTED_OUTPUT")
        }
        val invalidSequence = batchExample().also {
            it.withObject("range").put("fromSequence", 0)
        }
        val unknownRangeField = batchExample().also {
            it.withObject("range").put("unknown", true)
        }

        assertInvalid("TranscriptAnalysisRunApplied", invalidStatus)
        assertInvalid("TranscriptAnalysisRunApplied", invalidSequence)
        assertInvalid("TranscriptAnalysisRunApplied", unknownRangeField)
    }

    private fun candidateExample(): ObjectNode = contract.messageExample("ProposalChanged").deepCopy<ObjectNode>()

    private fun batchExample(): ObjectNode =
        contract.messageExample("TranscriptAnalysisRunApplied").deepCopy<ObjectNode>()

    private fun candidate(payload: ObjectNode): ObjectNode = payload.withObject("proposal")

    private fun assertInvalid(messageName: String, payload: ObjectNode) {
        assertThrows(AssertionError::class.java) {
            contract.assertJsonMessage(messageName, objectMapper.writeValueAsString(payload))
        }
    }
}
