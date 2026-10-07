package com.heymoa.analysis.application.dto

/**
 * 노트 정리 상태. 검토본이 없으면 [hasReview] 가 거짓이고 검토 쪽 값은 모두 0·빈 목록이다 — 화자는 검토본과 무관하게 센다.
 * 검토본이 확정됐으면 [confirmed] 가 참이고 정리할 항목은 없다.
 */
data class NoteTidyStatus(
    /** 참여자로 풀리지 않은 화자 라벨 수. */
    val unnamedSpeakerCount: Int,
    val hasReview: Boolean,
    val confirmed: Boolean,
    /** 확정 전 포함 항목 수. */
    val remainingItemCount: Int,
    /** 담당이나 기한이 빈 포함 항목(담당·기한을 받는 종류만). */
    val incompleteItems: List<IncompleteItem>,
) {
    data class IncompleteItem(
        val itemId: String,
        val content: String,
        val missingAssignee: Boolean,
        val missingDue: Boolean,
    )
}
