package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateHead
import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshotMaterial
import com.heymoa.contextclassification.application.dto.ContextSnapshotSegment
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

class ContextClassificationSnapshotTest {
    @Test
    fun `snapshot 조회는 repeatable read 트랜잭션 하나를 사용한다`() {
        val annotation = GetContextClassificationSnapshotService::class.java
            .getAnnotation(Transactional::class.java)

        assertThat(annotation).isNotNull
        assertThat(annotation.readOnly).isTrue()
        assertThat(annotation.isolation).isEqualTo(Isolation.REPEATABLE_READ)
    }

    @Test
    fun `maxSequence만 늘어도 snapshotKey는 바뀌지 않는다`() {
        val calculator = ContextSnapshotKeyCalculator()
        val material = material()

        assertThat(calculator(material.copy(maxSequence = 99)))
            .isEqualTo(calculator(material.copy(maxSequence = 2)))
    }

    @Test
    fun `회의가 끝나도 전사가 같으면 snapshotKey는 바뀌지 않는다`() {
        val calculator = ContextSnapshotKeyCalculator()
        val material = material()
        assertThat(calculator(material.copy(meetingEnded = true, boundarySequence = material.toSequence)))
            .isEqualTo(calculator(material))
    }

    @Test
    fun `후보 head 내용이 바뀌면 snapshotKey가 바뀐다`() {
        val calculator = ContextSnapshotKeyCalculator()
        val material = material()

        assertThat(
            calculator(
                material.copy(
                    candidateHeads = material.candidateHeads.map { it.copy(content = "변경된 결정") },
                ),
            ),
        ).isNotEqualTo(calculator(material))
    }

    @Test
    fun `context window는 batch 바로 앞의 연속 구간이어야 한다`() {
        val validator = ContextSnapshotRangeValidator()

        assertThatThrownBy {
            validator(
                afterSequence = 3,
                toSequence = 4,
                contextFromSequence = 1,
                contextWindow = listOf(segment(1), segment(3)),
                batch = listOf(segment(4)),
            )
        }.isInstanceOf(ContextSnapshotRangeInvalidException::class.java)
    }

    @Test
    fun `context window의 NFC code point 합계가 20000을 넘으면 거절한다`() {
        val validator = ContextSnapshotRangeValidator()

        assertThatThrownBy {
            validator(
                afterSequence = 1,
                toSequence = 2,
                contextFromSequence = 1,
                contextWindow = listOf(segment(1, "가".repeat(20_001))),
                batch = listOf(segment(2)),
            )
        }.isInstanceOf(ContextSnapshotRangeInvalidException::class.java)
    }

    @Test
    fun `batch도 toSequence까지 빈틈없는 연속 구간이어야 한다`() {
        val validator = ContextSnapshotRangeValidator()

        assertThatThrownBy {
            validator(
                afterSequence = 1,
                toSequence = 4,
                contextFromSequence = null,
                contextWindow = emptyList(),
                batch = listOf(segment(2), segment(4)),
            )
        }.isInstanceOf(ContextSnapshotRangeInvalidException::class.java)
    }

    @Test
    fun `context 시작이 batch 경계 뒤면 빈 window여도 거절한다`() {
        assertThatThrownBy {
            ContextSnapshotRangeValidator()(
                afterSequence = 3,
                toSequence = 4,
                contextFromSequence = 4,
                contextWindow = emptyList(),
                batch = listOf(segment(4)),
            )
        }.isInstanceOf(ContextSnapshotRangeInvalidException::class.java)
    }

    private fun material() = ContextClassificationSnapshotMaterial(
        schemaVersion = 1,
        noteId = "0HZX2K7M9Q4AB",
        afterSequence = 1,
        toSequence = 2,
        maxSequence = 2,
        meetingEnded = false,
        boundarySequence = null,
        contextWindow = listOf(segment(1)),
        batch = listOf(segment(2, "결정합니다")),
        candidateHeads = listOf(
            ContextCandidateHead(
                candidateId = "0HZX2K7M9Q4AC",
                ordinal = 1,
                revisionNo = 1,
                kind = ContextCandidateKind.DECISION,
                status = ContextCandidateStatus.OPEN,
                closeReason = null,
                content = "기존 결정",
                createdSequence = 1,
                lastEvidenceSequence = 1,
                aiSemanticRevisionCount = 1,
            ),
        ),
    )

    private fun segment(sequence: Long, text: String = "문맥") = ContextSnapshotSegment(
        segmentId = "0HZX2K7M9Q4A${('A'.code + sequence.toInt()).toChar()}",
        sequence = sequence,
        text = text,
        startedAtMs = sequence * 100,
        endedAtMs = sequence * 100 + 50,
    )
}
