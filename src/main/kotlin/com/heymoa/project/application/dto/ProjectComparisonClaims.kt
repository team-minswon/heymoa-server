package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeReference

/** 보관 입력과 대조할 참조입니다. 효과의 값과 생략 여부는 callback 원문에 보존합니다. */
data class ProjectComparisonClaims(val review: List<Claim>, val approved: List<Claim>) {
    data class Claim(val reference: KnowledgeReference, val evidence: List<String>)
}

data class ProjectComparisonSourceScope(
    val review: Map<KnowledgeReference, Set<String>>,
    val approved: Map<KnowledgeReference, Set<String>>,
    val segments: Set<String>,
) {
    fun contains(claims: ProjectComparisonClaims): Boolean = claims.review.all {
        review[it.reference]?.containsAll(it.evidence) == true && segments.containsAll(it.evidence)
    } && claims.approved.all {
        approved[it.reference]?.containsAll(it.evidence) == true
    }
}
