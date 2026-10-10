package com.heymoa.shared.application

/**
 * 승인 카드가 바꾼 필드 하나입니다. [field] 는 요청 본문의 필드 이름이고 요청 DTO 가 채웁니다. [before] 는 카드에 보인 바뀌기
 * 전 값입니다.
 *
 * 에이전트 수정은 판을 싣지 않습니다. 잠근 뒤 읽은 지금 값이 [before] 와 다르면 승인 뒤에 누가 그 필드를 바꾼 것이고,
 * [value] 로 덮되 [field] 를 [Patched.overwritten] 에 싣습니다 — 덮어쓰되 조용히 덮지 않습니다.
 */
data class FieldPatch<T>(val field: String, val value: T, val before: T) {
    /** 지금 값이 카드에 보인 값과 다르면 [field], 같으면 null 입니다. */
    fun overwritten(current: T): String? = field.takeIf { current != before }
}

/** 바꾼 필드만 덮어쓴 결과와, 승인 뒤 누가 바꾼 값을 덮은 필드 이름입니다. */
data class Patched<T>(val result: T, val overwritten: List<String>)
