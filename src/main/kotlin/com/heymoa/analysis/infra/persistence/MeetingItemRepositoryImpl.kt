package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingItemRepository
import com.heymoa.analysis.domain.MeetingItem
import com.heymoa.analysis.domain.MeetingItemEvidence
import com.heymoa.analysis.domain.MeetingItemSourceCandidate
import org.springframework.stereotype.Repository

@Repository
class MeetingItemRepositoryImpl(
    private val itemJpaRepository: MeetingItemJpaRepository,
    private val evidenceJpaRepository: MeetingItemEvidenceJpaRepository,
    private val sourceCandidateJpaRepository: MeetingItemSourceCandidateJpaRepository,
) : MeetingItemRepository {
    override fun saveItems(items: List<MeetingItem>): List<MeetingItem> = itemJpaRepository.saveAllAndFlush(items)

    override fun saveEvidence(evidence: List<MeetingItemEvidence>) {
        evidenceJpaRepository.saveAll(evidence)
    }

    override fun saveSourceCandidates(sources: List<MeetingItemSourceCandidate>) {
        sourceCandidateJpaRepository.saveAll(sources)
    }
}
