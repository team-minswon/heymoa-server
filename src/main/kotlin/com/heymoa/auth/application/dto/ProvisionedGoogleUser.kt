package com.heymoa.auth.application.dto

import com.heymoa.user.domain.User

data class ProvisionedGoogleUser(val user: User, val defaultWorkspaceId: String)
