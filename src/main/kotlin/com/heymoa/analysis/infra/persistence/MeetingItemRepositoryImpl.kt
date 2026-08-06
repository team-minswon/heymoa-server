package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingItemRepository
import com.heymoa.analysis.domain.MeetingItem
import com.heymoa.analysis.domain.MeetingItemEvidence
import org.springframework.stereotype.Repository

@Repository
class MeetingItemRepositoryImpl(
    private val itemJpaRepository: MeetingItemJpaRepository,
    private val evidenceJpaRepository: MeetingItemEvidenceJpaRepository,
) : MeetingItemRepository {
    override fun saveItems(items: List<MeetingItem>): List<MeetingItem> = itemJpaRepository.saveAllAndFlush(items)

    override fun saveEvidence(evidence: List<MeetingItemEvidence>) {
        evidenceJpaRepository.saveAll(evidence)
    }
}
