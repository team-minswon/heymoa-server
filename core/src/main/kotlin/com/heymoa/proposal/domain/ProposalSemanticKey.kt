package com.heymoa.proposal.domain

import com.heymoa.shared.domain.ProposalKind
import java.text.Normalizer

data class ProposalSemanticKey(val kind: ProposalKind, val normalizedContent: String) {
    companion object {
        fun of(kind: ProposalKind, content: String): ProposalSemanticKey =
            ProposalSemanticKey(kind, Normalizer.normalize(content, Normalizer.Form.NFC))

        fun hasDuplicate(keys: List<ProposalSemanticKey>): Boolean = keys.toSet().size != keys.size
    }
}
