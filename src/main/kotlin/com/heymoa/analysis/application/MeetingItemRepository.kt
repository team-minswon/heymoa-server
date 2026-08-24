package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingItem
import com.heymoa.analysis.domain.MeetingItemEvidence
import com.heymoa.analysis.domain.MeetingItemSourceCandidate

interface MeetingItemRepository {
    /** 저장하며 id를 채워 돌려준다 — 근거가 그 id를 참조하므로 항목을 먼저 flush해야 한다. */
    fun saveItems(items: List<MeetingItem>): List<MeetingItem>

    fun saveEvidence(evidence: List<MeetingItemEvidence>)

    fun saveSourceCandidates(sources: List<MeetingItemSourceCandidate>)
}
