package com.heymoa.project.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 같은 프로젝트·같은 목적에 더 새 요청이 보관돼 이 요청은 처리하지 않는다. 요청이 없는 것([ProjectAnalysisRequestNotFoundException])과
 * 응답은 같지만(ai 가 이 응답으로 메시지를 지운다) 로그에서는 갈라 읽어야 하는 정상 탈락이다.
 */
class ProjectAnalysisRequestSupersededException : BaseException("더 새 요청에 밀려 처리하지 않습니다.")
