package com.realillust.organization.application.exception

import com.realillust.common.domain.BaseException

class OrganizationForbiddenException(message: String = "조직 권한이 없습니다.") : BaseException(message)
