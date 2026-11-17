package com.heymoa.workspace.presentation.api.dto

import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size

data class WorkspaceNameConfirmationRequest(@field:NotNull @field:Size(max = 200) val workspaceName: String?)
