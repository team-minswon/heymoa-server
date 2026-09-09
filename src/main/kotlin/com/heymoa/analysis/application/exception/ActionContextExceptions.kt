package com.heymoa.analysis.application.exception

import com.heymoa.common.domain.BaseException

class ActionContextConflictException : BaseException("재분석할 검토 항목과 일치하지 않습니다.")
class ActionContextLimitExceededException : BaseException("직접 근거가 읽기 한도를 초과합니다.")
class ActionContextSourceUnavailableException : BaseException("재분석 근거를 일관되게 읽을 수 없습니다.")
