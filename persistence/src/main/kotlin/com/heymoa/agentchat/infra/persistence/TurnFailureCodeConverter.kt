package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.TurnFailureCode
import jakarta.persistence.AttributeConverter
import jakarta.persistence.Converter

/** 모르는 값은 [TurnFailureCode.UPSTREAM_ERROR] 로 접습니다. 새 코드를 저장한 뒤 롤백하면 `@Enumerated(STRING)` 은 그 행을 읽다 예외를 던집니다. */
@Converter
class TurnFailureCodeConverter : AttributeConverter<TurnFailureCode, String> {
    override fun convertToDatabaseColumn(attribute: TurnFailureCode?): String? = attribute?.name

    override fun convertToEntityAttribute(dbData: String?): TurnFailureCode? = dbData?.let { name ->
        TurnFailureCode.entries.firstOrNull { it.name == name } ?: TurnFailureCode.UPSTREAM_ERROR
    }
}
