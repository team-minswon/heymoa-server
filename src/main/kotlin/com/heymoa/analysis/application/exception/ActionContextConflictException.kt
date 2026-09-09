package com.heymoa.analysis.application.exception

import com.heymoa.common.domain.BaseException

class ActionContextConflictException : BaseException("재분석할 검토 항목과 일치하지 않습니다.")
