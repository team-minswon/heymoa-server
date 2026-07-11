package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceMember

interface WorkspaceMemberRepository {
    fun findById(id: String): WorkspaceMember?
}
