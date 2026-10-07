package com.heymoa.workspace.presentation.api.dto

/** 실제로 참여 기록이 사라진 회의 수. 되돌릴 수 없어 사람이 결과를 확인할 수 있어야 합니다. */
data class DeleteWorkspaceGuestResponse(val affectedNoteCount: Long)
