package com.heymoa.analysis.application

import com.heymoa.proposal.application.dto.AnalysisCandidateEvidenceLink
import com.heymoa.proposal.application.dto.AnalysisCandidateLedgerEntry
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/** Jackson 3 는 `SORT_CREATOR_PROPERTIES_FIRST` 가 기본이라 data class 는 알파벳 정렬 대신 선언 순서로 나갑니다. 그래서 해시 값을 박습니다. */
class AnalysisCandidateLedgerSnapshotFactoryTest :
    DescribeSpec({
        val factory = AnalysisCandidateLedgerSnapshotFactory()
        val entry = AnalysisCandidateLedgerEntry(
            candidateId = "0K9GVJT2C4P01",
            revision = 3,
            kind = ProposalKind.DECISION,
            status = ProposalStatus.CLOSED,
            closeReason = ProposalCloseReason.RESOLVED,
            content = "회의 결론입니다",
            evidenceLinks = listOf(AnalysisCandidateEvidenceLink("0K9GVJT2C4S01", 12, CitationRole.SUPPORTS)),
            createdSequence = 4,
            lastEvidenceSequence = 12,
            aiSemanticRevisionCount = 2,
        )

        describe("스냅샷 키") {
            it("고정 입력에 고정 해시를 준다") {
                factory("0K9GVJT2C4N01", listOf(entry)).snapshotKey shouldBe
                    "4f657c764bb647d202ff4a7713deb6057fdd5b4182ca551ed72322e67e40ea06"
            }

            it("후보 순서가 달라지면 해시도 달라진다") {
                val other = entry.copy(candidateId = "0K9GVJT2C4P02", revision = 1)
                factory("0K9GVJT2C4N01", listOf(entry, other)).snapshotKey shouldNotBe
                    factory("0K9GVJT2C4N01", listOf(other, entry)).snapshotKey
            }
        }
    })
