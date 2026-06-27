package com.realillust.organization.application.exception

import com.realillust.common.domain.BaseException

class OrganizationNotFoundException(message: String = "Organization not found.") : BaseException(message)
