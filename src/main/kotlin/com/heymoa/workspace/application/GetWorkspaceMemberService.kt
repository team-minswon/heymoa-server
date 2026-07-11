package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceMember
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceMemberService(private val workspaceMemberRepository: WorkspaceMemberRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(id: String): WorkspaceMember? = workspaceMemberRepository.findById(id)
}
