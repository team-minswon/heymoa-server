package com.heymoa.organization.application.exception

import com.heymoa.common.domain.BaseException

class OrganizationInvalidNameException(message: String = "조직 이름이 올바르지 않습니다.") : BaseException(message)
