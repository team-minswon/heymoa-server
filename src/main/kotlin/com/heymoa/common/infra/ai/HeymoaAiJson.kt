package com.heymoa.common.infra.ai

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.cfg.CoercionAction
import com.fasterxml.jackson.databind.cfg.CoercionInputShape
import com.fasterxml.jackson.databind.type.LogicalType

/**
 * heymoa-ai 결과를 읽는 엄격한 리더. 모르는 필드, 형 변환, 목록의 null 원소를 Jackson 오류로 거절해 모양 위반이 전부 필드
 * 경로를 갖게 합니다 — 코틀린 모듈은 `[null]` 원소를 통과시켜 두면 뒤에서 NPE 가 됩니다.
 */
fun ObjectMapper.heymoaAiReader(type: Class<*>) = copy().apply {
    setDefaultSetterInfo(JsonSetter.Value.forContentNulls(Nulls.FAIL))
    for (logical in listOf(LogicalType.Textual, LogicalType.Integer, LogicalType.Boolean)) {
        for (shape in listOf(
            CoercionInputShape.Integer,
            CoercionInputShape.Float,
            CoercionInputShape.Boolean,
            CoercionInputShape.String,
        )) {
            val own = when (logical) {
                LogicalType.Textual -> CoercionInputShape.String
                LogicalType.Integer -> CoercionInputShape.Integer
                else -> CoercionInputShape.Boolean
            }
            if (shape != own) coercionConfigFor(logical).setCoercion(shape, CoercionAction.Fail)
        }
    }
}.readerFor(type).with(
    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
    DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS,
).without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
