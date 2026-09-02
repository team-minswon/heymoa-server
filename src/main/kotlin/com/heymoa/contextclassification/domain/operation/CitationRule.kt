package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextEvidenceRole

data class CitationRule(
    val allowed: Set<ContextEvidenceRole>,
    val requiredAll: Set<ContextEvidenceRole> = emptySet(),
    val requiredAny: Set<ContextEvidenceRole> = emptySet(),
    val count: IntRange,
) {
    fun check(roles: List<ContextEvidenceRole>): CitationRuleViolation? = when {
        roles.size !in count -> CitationRuleViolation.COUNT
        roles.any { it !in allowed } -> CitationRuleViolation.ROLE_NOT_ALLOWED
        !roles.containsAll(requiredAll) -> CitationRuleViolation.ROLE_MISSING
        requiredAny.isNotEmpty() && roles.none { it in requiredAny } -> CitationRuleViolation.ROLE_MISSING
        else -> null
    }

    companion object {
        val NONE = CitationRule(allowed = emptySet(), count = 0..0)
    }
}
