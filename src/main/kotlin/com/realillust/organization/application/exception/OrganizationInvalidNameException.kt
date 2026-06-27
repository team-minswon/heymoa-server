package com.realillust.organization.application.exception

import com.realillust.common.domain.BaseException

class OrganizationInvalidNameException(message: String = "Organization name is invalid.") : BaseException(message)
