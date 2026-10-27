package com.heymoa.project.application

import com.heymoa.project.application.dto.CreateProjectTaskCommand
import com.heymoa.project.application.dto.ProjectTaskResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 할 일 하나를 만듭니다. 검사·저장·이력은 외부 에이전트의 생성과 같은 [CreateProjectTaskHandler] 를 지납니다. */
@Service
class CreateProjectTaskService(private val tasks: CreateProjectTaskHandler) {
    @Transactional
    operator fun invoke(command: CreateProjectTaskCommand): ProjectTaskResult = tasks.create(command)
}
