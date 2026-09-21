package com.heymoa.analysis.application

import com.heymoa.proposal.application.dto.AnalysisCandidateEvidenceLink
import com.heymoa.proposal.application.dto.AnalysisCandidateLedgerEntry
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalStatus
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * `snapshotKey` 는 **고정 입력에 고정 값**이어야 한다. 그 결정성을 만드는 것은
 * `SORT_PROPERTIES_ALPHABETICALLY` 인데, 이 장치는 **조용히 죽을 수 있다** --
 * Jackson 3 는 `SORT_CREATOR_PROPERTIES_FIRST` 가 기본 켜짐이고, Kotlin data class 는
 * 모든 속성이 생성자 속성이라 그쪽이 이겨서 **선언 순서**로 나간다.
 *
 * 그래서 이 검사는 해시의 **값**을 박는다. 존재만 보면(기존 검사들이 그랬다) 정렬이
 * 꺼져도 전부 초록이다.
 */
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
            // 기대값은 **Jackson 2 판(dev)에서 뽑았다.** 구현을 보고 적으면 거울이라,
            // 정렬이 꺼진 채로도 초록이 된다.
            it("고정 입력에 고정 해시를 준다") {
                factory("0K9GVJT2C4N01", listOf(entry)).snapshotKey shouldBe
                    "4f657c764bb647d202ff4a7713deb6057fdd5b4182ca551ed72322e67e40ea06"
            }

            // 이 팩토리는 목록을 **정렬하지 않는다.** 순서가 그대로 해시에 들어간다.
            // 그래서 결정성은 여기가 아니라 **호출부의 `ORDER BY` 가 보장한다** --
            // `ProposalQueryDaoImpl.findHeads` 는 `originSequence, proposalId` 로,
            // `findCitations` 는 `proposalId, revision, sequence, segmentId, role` 로
            // 전순서를 건다. 그 정렬이 빠지면 같은 원장이 매번 다른 해시를 낸다.
            it("후보 순서가 달라지면 해시도 달라진다") {
                val other = entry.copy(candidateId = "0K9GVJT2C4P02", revision = 1)
                factory("0K9GVJT2C4N01", listOf(entry, other)).snapshotKey shouldNotBe
                    factory("0K9GVJT2C4N01", listOf(other, entry)).snapshotKey
            }
        }
    })
