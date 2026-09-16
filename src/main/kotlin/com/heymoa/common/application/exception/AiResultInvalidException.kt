package com.heymoa.common.application.exception

import com.heymoa.common.domain.BaseException

/**
 * heymoa-ai 가 보낸 결과(접수 응답·callback)를 받지 않습니다. [rules] 는 서버가 기대는 불변식이 깨진 것이고,
 * [fields] 는 모양이 깨진 필드 경로입니다. 응답에는 싣지 않고 메시지로 로그 한 줄에 남습니다 — 필드 값은 담지 않습니다.
 */
class AiResultInvalidException(
    val analysisRequestId: String,
    val rules: List<Enum<*>> = emptyList(),
    val fields: List<String> = emptyList(),
) : BaseException("analysisRequestId=$analysisRequestId, rules=$rules, fields=$fields")
