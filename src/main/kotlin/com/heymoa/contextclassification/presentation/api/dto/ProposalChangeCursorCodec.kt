package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.exception.ProposalChangeCursorInvalidException

/** wire 에서는 불투명 문자열이다. 소비자는 마지막 행의 cursor 를 다음 since 로 그대로 넘긴다. */
object ProposalChangeCursorCodec {
    const val PATTERN = "^[A-Za-z0-9_-]{1,64}$"

    private val FORMAT = Regex("^[0-9]{1,18}$")

    fun encode(cursor: Long): String = cursor.toString()

    fun decode(value: String): Long {
        if (!FORMAT.matches(value)) throw ProposalChangeCursorInvalidException()
        return value.toLong()
    }
}
