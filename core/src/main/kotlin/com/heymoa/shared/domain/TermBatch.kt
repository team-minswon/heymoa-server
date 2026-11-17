package com.heymoa.shared.domain

enum class TermRejectReason { LIMIT, TOO_LONG, BLANK }

data class RejectedTerm(val term: String, val reason: TermRejectReason)

object TermBatch {
    class Plan(val fresh: List<String>, val existingKeys: List<String>, val rejected: List<RejectedTerm>)

    fun plan(raw: List<String>, isExisting: (key: String) -> Boolean, capacity: Int): Plan {
        val seen = HashSet<String>()
        val fresh = ArrayList<String>()
        val existing = ArrayList<String>()
        val rejected = ArrayList<RejectedTerm>()
        for (item in raw) {
            val term = singleLine(item)
            if (term.isEmpty()) {
                rejected += RejectedTerm("", TermRejectReason.BLANK)
                continue
            }
            if (term.length > TermText.MAX_LENGTH) {
                rejected += RejectedTerm(term.take(TermText.MAX_LENGTH), TermRejectReason.TOO_LONG)
                continue
            }
            val key = TermText.key(term)
            if (!seen.add(key)) continue
            when {
                isExisting(key) -> existing += key
                fresh.size >= capacity -> rejected += RejectedTerm(term, TermRejectReason.LIMIT)
                else -> fresh += term
            }
        }
        return Plan(fresh, existing, rejected)
    }
}
