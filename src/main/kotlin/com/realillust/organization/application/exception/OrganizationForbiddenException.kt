package com.realillust.organization.application.exception

import com.realillust.common.domain.BaseException

class OrganizationForbiddenException(message: String = "Organization permission denied.") : BaseException(message)
