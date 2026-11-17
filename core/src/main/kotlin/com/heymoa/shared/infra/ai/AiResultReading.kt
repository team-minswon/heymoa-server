package com.heymoa.shared.infra.ai

import com.heymoa.shared.application.exception.AiResultInvalidException
import jakarta.validation.Validator
import tools.jackson.core.JacksonException

fun <T : Any> receivedAiResult(analysisRequestId: String, validator: Validator, at: String = "", read: () -> T): T {
    val value = try {
        read()
    } catch (failure: JacksonException) {
        throw AiResultInvalidException(analysisRequestId, fields = listOf(at + failure.fieldPath()))
    }
    val fields = validator.validate(value).map { it.propertyPath.toString() }.distinct().sorted()
    if (fields.isNotEmpty()) throw AiResultInvalidException(analysisRequestId, fields = fields.map { at + it })
    return value
}

fun <T : Any> storedAiResult(read: () -> T): T = try {
    read()
} catch (failure: JacksonException) {
    error("저장한 AI 결과 원문을 읽지 못했습니다: field=${failure.fieldPath()}")
}

fun JacksonException.fieldPath(): String {
    val path = this.path
    if (path.isEmpty()) return "$"
    return path.joinToString("") { ref -> ref.propertyName?.let { ".$it" } ?: "[${ref.index}]" }.removePrefix(".")
}
