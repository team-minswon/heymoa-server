package com.heymoa.project.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 확장 조회의 요청 예산이 설정 상한을 넘었다. **`GlobalExceptionHandler` 에 분기를 두지 않는다** —
 * 형식 검증 실패와 같은 400 `BAD_REQUEST` 이고, 소비자가 "인자를 고쳐라"를 알기에 그것으로 충분하다.
 */
class ProjectKnowledgeTraversalInvalidException : BaseException()
