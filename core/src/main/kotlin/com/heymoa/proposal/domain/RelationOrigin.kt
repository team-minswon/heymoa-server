package com.heymoa.proposal.domain

/** 병합으로 옮겨 온 관계의 원래 끝점입니다. 기록으로만 담고 대조하지 않습니다. */
data class RelationOrigin(val source: ProposalKey, val target: ProposalKey, val kind: String)
