package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.cfg.CoercionAction
import com.fasterxml.jackson.databind.cfg.CoercionInputShape
import com.fasterxml.jackson.databind.type.LogicalType

internal fun ObjectMapper.meetingAnalysisReader(type: Class<*>) = copy().apply {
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
