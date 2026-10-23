package com.heymoa.workspace.domain

/** 워크스페이스 삭제 상태 기계(PRO-69, APP-1380). DELETING 에서 돌아가지 않는다 — 행이 사라지면 끝이다. */
enum class WorkspaceStatus {
    ACTIVE,
    DELETING,
}
