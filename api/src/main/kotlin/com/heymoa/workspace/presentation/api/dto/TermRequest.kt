package com.heymoa.workspace.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.shared.domain.TermText

/** 워크스페이스·프로젝트 용어 사전이 같이 쓰는 용어 추가 요청이다. */
data class TermRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = TermText.MAX_LENGTH)
    val term: String,
)
