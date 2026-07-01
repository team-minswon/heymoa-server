package com.realillust.organization.application.exception

import com.realillust.common.domain.BaseException

class OrganizationNotFoundException(message: String = "조직을 찾을 수 없습니다.") : BaseException(message)
