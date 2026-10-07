package com.heymoa.proposal.domain

import com.heymoa.shared.domain.ProposalKind
import java.text.Normalizer

/**
 * 명제 하나의 "의미"를 가르는 키다. kind 와 NFC 정규화한 content 가 같으면 같은 의미로 본다.
 * 한 RESOLVE 가 낸 결과끼리 의미가 겹치면 같은 명제가 둘 생기므로 apply 가 거절한다.
 */
data class ProposalSemanticKey(val kind: ProposalKind, val normalizedContent: String) {
    companion object {
        fun of(kind: ProposalKind, content: String): ProposalSemanticKey =
            ProposalSemanticKey(kind, Normalizer.normalize(content, Normalizer.Form.NFC))

        /** 한 연산이 여러 후보를 낼 때(RESOLVE 결과) 의미가 겹치는 것이 있으면 true 다. */
        fun hasDuplicate(keys: List<ProposalSemanticKey>): Boolean = keys.toSet().size != keys.size
    }
}
