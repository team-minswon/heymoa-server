package com.heymoa.project.presentation.api.dto

object ProjectKnowledgeChangeCursorCodec {
    const val PATTERN = "^[0-9]{1,18}:[0-9A-HJKMNP-TV-Z]{13}$"

    fun encode(approvalVersion: Long, itemId: String) = "$approvalVersion:$itemId"

    fun decode(cursor: String): Pair<Long, String> = cursor.split(':').let { (version, itemId) ->
        version.toLong() to
            itemId
    }
}
