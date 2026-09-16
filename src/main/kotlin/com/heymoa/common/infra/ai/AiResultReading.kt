package com.heymoa.common.infra.ai

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonMappingException
import com.heymoa.common.application.exception.AiResultInvalidException
import jakarta.validation.Validator

/**
 * heymoa-ai 가 보낸 결과를 받습니다. Jackson 이 못 읽거나 validator 규칙이 깨지면 그 필드 경로를 든
 * [AiResultInvalidException] 입니다. [at] 은 경로 앞에 붙일 자리(영역 이름 같은 것)입니다. validator 경로에서
 * `@AssertTrue` 메서드는 `is` 를 뗀 이름이고, 값은 담지 않습니다.
 */
fun <T : Any> receivedAiResult(analysisRequestId: String, validator: Validator, at: String = "", read: () -> T): T {
    val value = try {
        read()
    } catch (failure: JsonProcessingException) {
        throw AiResultInvalidException(analysisRequestId, fields = listOf(at + failure.fieldPath()))
    }
    val fields = validator.validate(value).map { it.propertyPath.toString() }.distinct().sorted()
    if (fields.isNotEmpty()) throw AiResultInvalidException(analysisRequestId, fields = fields.map { at + it })
    return value
}

/**
 * 서버가 쓰거나 수신이 검사해 저장한 원문을 다시 읽습니다. 못 읽으면 AI 가 아니라 서버의 불변식이 깨진 것이라 500 입니다.
 * Jackson 원래 메시지는 본문 일부를 담아서 원인으로 넘기지 않고 필드 경로만 남깁니다.
 */
fun <T : Any> storedAiResult(read: () -> T): T = try {
    read()
} catch (failure: JsonProcessingException) {
    error("저장한 AI 결과 원문을 읽지 못했습니다: field=${failure.fieldPath()}")
}

/** 읽다 깨진 필드 경로. 값과 원래 메시지는 버립니다. 필드를 짚을 수 없는 문법 오류는 `$` 입니다. */
fun JsonProcessingException.fieldPath(): String {
    val path = (this as? JsonMappingException)?.path.orEmpty()
    if (path.isEmpty()) return "$"
    return path.joinToString("") { ref -> ref.fieldName?.let { ".$it" } ?: "[${ref.index}]" }.removePrefix(".")
}
