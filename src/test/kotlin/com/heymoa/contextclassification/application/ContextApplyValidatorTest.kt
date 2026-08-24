package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshotMaterial
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.security.MessageDigest

class ContextApplyValidatorTest {
    private val validator = ContextApplyValidator()

    @Test
    fun `snapshot과 일치하는 provenance와 count를 받는다`() {
        assertThatCode { validator(command(), material()) }.doesNotThrowAnyException()
    }

    @Test
    fun `delta와 drop ordinal 합집합이 rawDeltaCount와 다르면 거절한다`() {
        assertThatThrownBy { validator(command().copy(rawDeltaCount = 2), material()) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `segment 원문과 다른 renderedTextHash를 거절한다`() {
        val command = command().copy(
            renderedLineMap = command().renderedLineMap.map { it.copy(renderedTextHash = "0".repeat(64)) },
        )

        assertThatThrownBy { validator(command, material()) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `CREATE evidence가 REFERENCES뿐이면 거절한다`() {
        val delta = command().deltas.single() as CreateDelta
        val command = command().copy(
            deltas = listOf(delta.copy(evidence = listOf(ContextEvidence(ContextEvidenceRole.REFERENCES, 1)))),
        )

        assertThatThrownBy { validator(command, material()) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    private fun command() = ApplyContextClassificationCommand(
        noteId = NOTE_ID,
        runKey = "validator-run",
        payloadHash = "a".repeat(64),
        snapshotKey = "b".repeat(64),
        fromSequence = 1,
        toSequence = 1,
        renderedLineMap = listOf(RenderedContextLine(1, ContextLineSource.BATCH, SEGMENT_ID, 1, 0, 3, sha("결정함"))),
        deltas = listOf(
            CreateDelta(
                0,
                ContextCandidateKind.DECISION,
                "결정",
                listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, 1)),
                emptyList(),
            ),
        ),
        drops = emptyList(),
        partialInvalid = false,
    )

    private fun material() = ContextClassificationSnapshotMaterial(
        schemaVersion = 1,
        noteId = NOTE_ID,
        afterSequence = 0,
        toSequence = 1,
        maxSequence = 1,
        meetingEnded = false,
        boundarySequence = null,
        contextWindow = emptyList(),
        batch = listOf(
            com.heymoa.contextclassification.application.dto.ContextSnapshotSegment(SEGMENT_ID, 1, "결정함", 0, 100),
        ),
        candidateHeads = emptyList(),
    )

    private fun sha(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    companion object {
        private const val NOTE_ID = "0HZX2K7M9Q4AB"
        private const val SEGMENT_ID = "0HZX2K7M9Q4AC"
    }
}
