package com.heymoa.shared.infra.ai

import com.fasterxml.jackson.annotation.Nulls
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.ObjectReader
import tools.jackson.databind.cfg.CoercionAction
import tools.jackson.databind.cfg.CoercionInputShape
import tools.jackson.databind.cfg.EnumFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.type.LogicalType

/**
 * 모르는 필드·형 변환·목록의 null 원소를 Jackson 오류로 거절합니다(코틀린 모듈은 `[null]` 원소를 통과시켜 뒤에서 NPE 가 됩니다). Jackson 3 매퍼는 불변이라 `rebuild()` 로
 * 다시 짓습니다.
 */
fun JsonMapper.heymoaAiReader(type: Class<*>): ObjectReader {
    val builder = rebuild().changeDefaultNullHandling { it.withContentNulls(Nulls.FAIL) }
    for (logical in listOf(LogicalType.Textual, LogicalType.Integer, LogicalType.Boolean)) {
        val own = when (logical) {
            LogicalType.Textual -> CoercionInputShape.String
            LogicalType.Integer -> CoercionInputShape.Integer
            else -> CoercionInputShape.Boolean
        }
        builder.withCoercionConfig(logical) { config ->
            for (shape in listOf(
                CoercionInputShape.Integer,
                CoercionInputShape.Float,
                CoercionInputShape.Boolean,
                CoercionInputShape.String,
            )) {
                if (shape != own) config.setCoercion(shape, CoercionAction.Fail)
            }
        }
    }
    return builder.build()
        .readerFor(type)
        .with(
            DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
            DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
        )
        .with(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
        .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
}
