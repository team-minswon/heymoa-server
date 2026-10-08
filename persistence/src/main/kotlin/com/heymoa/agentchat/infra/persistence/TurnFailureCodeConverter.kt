package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.TurnFailureCode
import jakarta.persistence.AttributeConverter
import jakarta.persistence.Converter

/**
 * `failure_code` 를 읽을 때 모르는 값이면 [TurnFailureCode.UPSTREAM_ERROR] 로 접는다.
 *
 * 새 server 가 새 코드를 저장한 뒤 구 server 로 롤백하면 `@Enumerated(STRING)` 은 그 행을 읽다가
 * 예외를 던져 히스토리 조회 전체가 죽는다. 값은 DB 에 그대로 두고 읽는 쪽만 접는다.
 */
@Converter
class TurnFailureCodeConverter : AttributeConverter<TurnFailureCode, String> {
    override fun convertToDatabaseColumn(attribute: TurnFailureCode?): String? = attribute?.name

    override fun convertToEntityAttribute(dbData: String?): TurnFailureCode? = dbData?.let { name ->
        TurnFailureCode.entries.firstOrNull { it.name == name } ?: TurnFailureCode.UPSTREAM_ERROR
    }
}
