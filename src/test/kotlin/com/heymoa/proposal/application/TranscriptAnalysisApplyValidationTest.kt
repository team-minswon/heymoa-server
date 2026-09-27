package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.proposal.domain.operation.ProposalDraft
import com.heymoa.proposal.domain.operation.ReaffirmOperation
import com.heymoa.proposal.domain.operation.ResolveOperation
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

/**
 * DB 없이 서는 거절 사유만 본다. 구간 줄 수(SEQUENCE_RANGE_INVALID)·대상 조회·잠금은 [ApplyTranscriptAnalysisRunServiceIT] 가
 * 본다.
 */
class TranscriptAnalysisApplyValidationTest :
    DescribeSpec({
        val metadataMaxBytes = 16L
        val validation = TranscriptAnalysisApplyValidation(metadataMaxBytes)
        val segment = "0HZX2K7M9Q4S1"
        val sequences = mapOf(segment to 1L)
        val question = Proposal.first("0HZX2K7M9Q4P1", 1, ProposalKind.QUESTION, "질문?", 1, "{}")

        fun supports(segmentId: String = segment) = Citation(segmentId, CitationRole.SUPPORTS, "{}")

        fun create(content: String = "결정", citations: List<Citation> = listOf(supports()), metadata: String = "{}") =
            ProposalDelta(CreateOperation, null, ProposalKind.DECISION, content, emptyList(), citations, metadata, "{}")

        fun reaffirm(target: ProposalKey) =
            ProposalDelta(ReaffirmOperation, target, null, null, emptyList(), listOf(supports()), "{}", "{}")

        fun resolve(vararg results: ProposalDraft) =
            ProposalDelta(ResolveOperation, question.key, null, null, results.toList(), emptyList(), "{}", "{}")

        fun rejected(vararg deltas: ProposalDelta, heads: List<Proposal> = listOf(question)): String =
            shouldThrow<TranscriptAnalysisApplyInvalidException> {
                validation.validate(
                    ApplyTranscriptAnalysisRunCommand(
                        "0HZX2K7M9Q4AN",
                        "0HZX2K7M9Q4AR",
                        1,
                        1,
                        deltas.toList(),
                        emptyList(),
                    ),
                    heads.associateBy { it.key.proposalId },
                    sequences,
                )
            }.reason

        it("맞는 요청은 통과한다") {
            shouldNotThrowAny {
                validation.validate(
                    ApplyTranscriptAnalysisRunCommand(
                        "0HZX2K7M9Q4AN",
                        "0HZX2K7M9Q4AR",
                        1,
                        1,
                        listOf(create()),
                        emptyList(),
                    ),
                    emptyMap(),
                    sequences,
                )
            }
        }

        it("delta 와 drop 을 합쳐 상한을 넘으면 거절한다") {
            val deltas = (1..5).map { create("결정$it") }
            val drops = List(3) { TranscriptAnalysisDropReason.SCHEMA_INVALID }

            shouldThrow<TranscriptAnalysisApplyInvalidException> {
                validation.validate(
                    ApplyTranscriptAnalysisRunCommand("0HZX2K7M9Q4AN", "0HZX2K7M9Q4AR", 1, 1, deltas, drops),
                    emptyMap(),
                    sequences,
                )
            }.reason shouldBe TranscriptAnalysisRejectReason.DELTA_COUNT_EXCEEDED.name
        }

        it("RESOLVE 결과까지 센 의미 단위가 상한을 넘으면 거절한다") {
            val draft = { n: Int -> ProposalDraft(ProposalKind.DECISION, "답$n", emptyList(), "{}") }
            val deltas = (1..3).map { create("결정$it") } + resolve(draft(1), draft(2), draft(3)) +
                resolve(draft(4), draft(5), draft(6))

            rejected(*deltas.toTypedArray()) shouldBe
                TranscriptAnalysisRejectReason.SEMANTIC_UNIT_COUNT_EXCEEDED.name
        }

        it("한 run 이 같은 명제를 두 번 겨누면 거절한다") {
            rejected(reaffirm(question.key), reaffirm(question.key)) shouldBe
                TranscriptAnalysisRejectReason.TARGET_DUPLICATED.name
        }

        it("대상의 판이 지금 판과 다르면 거절한다") {
            rejected(reaffirm(question.key.next())) shouldBe
                TranscriptAnalysisRejectReason.TARGET_REVISION_MISMATCH.name
        }

        it("닫힌 명제를 겨누면 거절한다") {
            val closed = question.close(2, ProposalCloseReason.RETRACTED, "{}")

            rejected(reaffirm(closed.key), heads = listOf(closed)) shouldBe
                TranscriptAnalysisRejectReason.TARGET_NOT_OPEN.name
        }

        it("RESOLVE 결과 둘이 같은 의미면 거절한다") {
            val same = ProposalDraft(ProposalKind.DECISION, "답", emptyList(), "{}")

            rejected(resolve(same, same)) shouldBe
                TranscriptAnalysisRejectReason.RESULT_SEMANTIC_DUPLICATE.name
        }

        it("같은 줄을 같은 역할로 두 번 인용하면 거절한다") {
            rejected(create(citations = listOf(supports(), supports()))) shouldBe
                TranscriptAnalysisRejectReason.CITATION_DUPLICATED.name
        }

        it("노트에 없는 줄을 인용하면 거절한다") {
            rejected(create(citations = listOf(supports("0HZX2K7M9Q4S9")))) shouldBe
                TranscriptAnalysisRejectReason.CITATION_SEGMENT_UNKNOWN.name
        }

        it("메타데이터가 상한 바이트를 넘으면 거절하고 상한 그대로는 받는다") {
            val atLimit = "{\"k\":\"가가ab\"}"
            atLimit.toByteArray().size shouldBe metadataMaxBytes.toInt()

            shouldNotThrowAny {
                validation.validate(
                    ApplyTranscriptAnalysisRunCommand(
                        "0HZX2K7M9Q4AN",
                        "0HZX2K7M9Q4AR",
                        1,
                        1,
                        listOf(create(metadata = atLimit)),
                        emptyList(),
                    ),
                    emptyMap(),
                    sequences,
                )
            }
            rejected(create(metadata = "$atLimit ")) shouldBe TranscriptAnalysisRejectReason.METADATA_TOO_LARGE.name
        }
    })
