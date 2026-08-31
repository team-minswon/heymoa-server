package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ContextCandidateHead
import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshotMaterial
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.ContextShortlistChannel
import com.heymoa.contextclassification.application.dto.ContextSnapshotSegment
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.application.dto.ResolveDelta
import com.heymoa.contextclassification.application.dto.ResolveResult
import com.heymoa.contextclassification.application.dto.ShortlistedContextCandidate
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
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
    fun `window 줄을 SUPPORTS로 인용하면 EVIDENCE_SOURCE_MISMATCH로 거절한다`() {
        val (command, material) = windowContract()
        val windowSupports = command.copy(
            deltas = listOf(
                CreateDelta(
                    0,
                    ContextCandidateKind.DECISION,
                    "결정",
                    listOf(
                        ContextEvidence(ContextEvidenceRole.SUPPORTS, 1),
                        ContextEvidence(ContextEvidenceRole.SUPPORTS, 3),
                    ),
                    emptyList(),
                ),
            ),
        )

        assertThatThrownBy { validator(windowSupports, material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
            .hasFieldOrPropertyWithValue("reason", ContextApplyRejectReason.EVIDENCE_SOURCE_MISMATCH)
    }

    @Test
    fun `payloadHash가 계산값과 다르면 PAYLOAD_HASH_MISMATCH로 거절한다`() {
        assertThatThrownBy { validator(command().copy(calculatedPayloadHash = "c".repeat(64)), material()) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
            .hasFieldOrPropertyWithValue("reason", ContextApplyRejectReason.PAYLOAD_HASH_MISMATCH)
    }

    @Test
    fun `segment 원문과 다른 renderedTextHash는 RENDERED_HASH_MISMATCH로 거절한다`() {
        val command = command().copy(
            renderedLineMap = listOf(RenderedContextLine(1, ContextLineSource.BATCH, SEGMENT_ID, 1, 0, 3, sha("딴판"))),
        )

        assertThatThrownBy { validator(command, material()) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
            .hasFieldOrPropertyWithValue("reason", ContextApplyRejectReason.RENDERED_HASH_MISMATCH)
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

    @Test
    fun `snapshot window의 contiguous rendered suffix를 받는다`() {
        val (command, material) = windowContract()

        assertThatCode { validator(command, material) }.doesNotThrowAnyException()
    }

    @Test
    fun `rendered window 중간에 sequence 구멍이 있으면 거절한다`() {
        val (command, material) = windowContract()
        val withHole = command.copy(renderedLineMap = command.renderedLineMap.filter { it.sequence != 3L })

        assertThatThrownBy { validator(withHole, material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `가장 오래된 rendered window는 원문 끝까지의 suffix여야 한다`() {
        val (command, material) = windowContract()
        val substring = command.copy(
            renderedLineMap = command.renderedLineMap.map {
                if (it.sequence == 2L) it.copy(endOffset = 3, renderedTextHash = sha("나다")) else it
            },
        )

        assertThatThrownBy { validator(substring, material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `batch segment를 하나라도 빼면 거절한다`() {
        val (command, material) = windowContract()
        val missingBatch = command.copy(renderedLineMap = command.renderedLineMap.dropLast(1))

        assertThatThrownBy { validator(missingBatch, material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `snapshot context가 있는데 rendered window가 비면 거절한다`() {
        val (command, material) = windowContract()
        val batchOnly = command.copy(
            renderedLineMap = listOf(command.renderedLineMap.last().copy(line = 1)),
            deltas = listOf(
                (command.deltas.single() as CreateDelta).copy(
                    evidence = listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, 1)),
                ),
            ),
        )

        assertThatThrownBy { validator(batchOnly, material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `가장 오래된 window 뒤 segment의 partial offset을 거절한다`() {
        val (command, material) = windowContract()
        val partialSecond = command.copy(
            renderedLineMap = command.renderedLineMap.map {
                if (it.sequence == 3L) it.copy(startOffset = 1, renderedTextHash = sha("바사아")) else it
            },
        )

        assertThatThrownBy { validator(partialSecond, material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `batch의 partial offset을 거절한다`() {
        val (command, material) = windowContract()
        val partialBatch = command.copy(
            renderedLineMap = command.renderedLineMap.map {
                if (it.source == ContextLineSource.BATCH) {
                    it.copy(startOffset = 1, renderedTextHash = sha("정함"))
                } else {
                    it
                }
            },
        )

        assertThatThrownBy { validator(partialBatch, material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `contextFromSequence는 1 이상 batch 시작 미만이어야 한다`() {
        val (command, material) = windowContract()

        assertThatThrownBy { validator(command.copy(contextFromSequence = 0), material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
        assertThatThrownBy { validator(command.copy(contextFromSequence = command.fromSequence), material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `RESOLVE 결과 둘의 kind와 정규화 content가 같으면 거절한다`() {
        // 읽기 경로(ContextOperationOutboxDecoder)가 같은 기준으로 거절한다. 여기서 통과시키면
        // 원장에는 들어가는데 outbox 만 영구 격리되어 후보 변경 이벤트가 영영 안 나간다.
        val (command, material) = resolveContract(secondContent = "같은 결정")

        assertThatThrownBy { validator(command, material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `RESOLVE 결과의 content가 NFC 정규화 후에만 같아도 거절한다`() {
        // "각" 을 조합형(U+1100 U+1161 U+11A8)으로 적으면 바이트는 다르지만 NFC 후 같다.
        val (command, material) = resolveContract(
            firstContent = "\uAC01",
            secondContent = "\u1100\u1161\u11A8",
        )

        assertThatThrownBy { validator(command, material) }
            .isInstanceOf(ContextApplyInvalidException::class.java)
    }

    @Test
    fun `RESOLVE 결과의 의미가 다르면 받는다`() {
        val (command, material) = resolveContract(secondContent = "다른 결정")

        assertThatCode { validator(command, material) }.doesNotThrowAnyException()
    }

    /** QUESTION 하나를 결과 둘로 닫는 RESOLVE. 결과의 content 만 바꿔가며 의미 중복을 본다. */
    private fun resolveContract(
        firstContent: String = "같은 결정",
        secondContent: String,
    ): Pair<ApplyContextClassificationCommand, ContextClassificationSnapshotMaterial> {
        val evidence = listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, 1))
        val head = ContextCandidateHead(
            candidateId = QUESTION_ID,
            ordinal = 0,
            revisionNo = 1,
            kind = ContextCandidateKind.QUESTION,
            status = ContextCandidateStatus.OPEN,
            closeReason = null,
            content = "무엇을 정하나",
            createdSequence = 1,
            lastEvidenceSequence = 1,
            aiSemanticRevisionCount = 0,
        )
        val command = command().copy(
            shortlist = listOf(ShortlistedContextCandidate(0, QUESTION_ID, ContextShortlistChannel.RECENT)),
            deltas = listOf(
                ResolveDelta(
                    0,
                    QUESTION_ID,
                    1,
                    listOf(
                        ResolveResult(0, ContextCandidateKind.DECISION, firstContent, evidence, emptyList()),
                        ResolveResult(1, ContextCandidateKind.DECISION, secondContent, evidence, emptyList()),
                    ),
                ),
            ),
            semanticUnitCount = 2,
        )
        return command to material().copy(candidateHeads = listOf(head))
    }

    private fun command() = ApplyContextClassificationCommand(
        noteId = NOTE_ID,
        runKey = "0J0000VADATR1",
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

    private fun windowContract(): Pair<ApplyContextClassificationCommand, ContextClassificationSnapshotMaterial> {
        val window = listOf(
            ContextSnapshotSegment("0HZX2K7M9Q4A1", 1, "가나다라", 0, 10),
            ContextSnapshotSegment("0HZX2K7M9Q4A2", 2, "가나다라", 10, 20),
            ContextSnapshotSegment("0HZX2K7M9Q4A3", 3, "마바사아", 20, 30),
        )
        val batch = listOf(ContextSnapshotSegment("0HZX2K7M9Q4A4", 4, "결정함", 30, 40))
        val material = ContextClassificationSnapshotMaterial(
            schemaVersion = 1,
            noteId = NOTE_ID,
            afterSequence = 3,
            toSequence = 4,
            maxSequence = 4,
            meetingEnded = false,
            boundarySequence = null,
            contextWindow = window,
            batch = batch,
            candidateHeads = emptyList(),
        )
        val command = command().copy(
            fromSequence = 4,
            toSequence = 4,
            contextFromSequence = 1,
            contextFromSequenceOmitted = false,
            renderedLineMap = listOf(
                RenderedContextLine(1, ContextLineSource.WINDOW, window[1].segmentId, 2, 1, 4, sha("나다라")),
                RenderedContextLine(2, ContextLineSource.WINDOW, window[2].segmentId, 3, 0, 4, sha("마바사아")),
                RenderedContextLine(3, ContextLineSource.BATCH, batch[0].segmentId, 4, 0, 3, sha("결정함")),
            ),
            deltas = listOf(
                CreateDelta(
                    0,
                    ContextCandidateKind.DECISION,
                    "결정",
                    listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, 3)),
                    emptyList(),
                ),
            ),
        )
        return command to material
    }

    private fun sha(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    companion object {
        private const val QUESTION_ID = "0J0000QUESTN1"
        private const val NOTE_ID = "0HZX2K7M9Q4AB"
        private const val SEGMENT_ID = "0HZX2K7M9Q4AC"
    }
}
