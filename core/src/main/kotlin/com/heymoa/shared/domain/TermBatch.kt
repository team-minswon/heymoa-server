package com.heymoa.shared.domain

/**
 * 용어 일괄 추가에서 들어가지 못한 이유다. 요청 전체를 막지 않고 항목마다 알려 준다.
 * 외부 계약의 값이라 `ExposedEnumContractTest` 가 값 집합을 지킨다.
 */
enum class TermRejectReason { LIMIT, TOO_LONG, BLANK }

/** 들어가지 못한 용어와 이유. [term] 은 정리한 표기이고 [TermRejectReason.TOO_LONG] 은 앞 [TermText.MAX_LENGTH] 자만 싣는다. */
data class RejectedTerm(val term: String, val reason: TermRejectReason)

/**
 * 일괄 추가 한 번을 항목마다 가르는 순수 규칙. 워크스페이스·프로젝트 서비스가 같이 쓴다.
 *
 * 앞에서부터 차례로 보며 [TermText.key] 가 같은 입력 안 중복은 첫 번째만 본다. 이미 있는 용어는 [Plan.existingKeys] 에 모으고,
 * 새 용어는 [capacity] 개까지 [Plan.fresh] 로 받고 넘치면 [TermRejectReason.LIMIT] 으로 돌려준다.
 */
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
