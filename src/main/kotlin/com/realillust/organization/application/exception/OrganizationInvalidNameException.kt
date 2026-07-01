package com.realillust.organization.application.exception

import com.realillust.common.domain.BaseException

class OrganizationInvalidNameException(message: String = "조직 이름이 올바르지 않습니다.") : BaseException(message)
