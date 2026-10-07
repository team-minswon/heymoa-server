package com.heymoa.project.presentation.api.dto

/** 변경분 이어 읽기 커서입니다. 첫 쪽이 본 승인 판과 마지막 항목 ID 를 `판:ID` 로 묶습니다. 형식은 [PATTERN] 으로 검사합니다. */
object ProjectKnowledgeChangeCursorCodec {
    const val PATTERN = "^[0-9]{1,18}:[0-9A-HJKMNP-TV-Z]{13}$"

    fun encode(approvalVersion: Long, itemId: String) = "$approvalVersion:$itemId"

    fun decode(cursor: String): Pair<Long, String> = cursor.split(':').let { (version, itemId) ->
        version.toLong() to
            itemId
    }
}
