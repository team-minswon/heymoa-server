package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.DefaultParameterNameDiscoverer
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.type.filter.AnnotationTypeFilter
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RequestParam

class AgentApiCoverageTest {
    @Test
    fun `에이전트 컨트롤러의 매핑은 전부 읽기나 승인한 쓰기로 표시돼 있다`() {
        val scanner = ClassPathScanningCandidateComponentProvider(false).apply {
            addIncludeFilter(AnnotationTypeFilter(AgentApi::class.java))
            addExcludeFilter { reader, _ ->
                reader.classMetadata.className.startsWith(AgentApiCoverageTest::class.java.name)
            }
        }
        val classes = scanner.findCandidateComponents("com.heymoa").map { Class.forName(it.beanClassName) }

        assertThat(classes).contains(
            AgentApiFixtureController::class.java,
            InternalAnalysisAgentController::class.java,
            InternalDiarizationAgentController::class.java,
            InternalNoteAgentController::class.java,
            InternalNoteResultMailController::class.java,
            InternalNotificationAgentController::class.java,
            InternalProjectAgentController::class.java,
            InternalProposalAgentController::class.java,
            InternalWorkspaceAgentController::class.java,
        )
        assertThat(classes.flatMap(::violations)).isEmpty()
    }

    @Test
    fun `표시가 빠진 매핑을 잡는다`() {
        assertThat(violations(Violating::class.java)).containsExactlyInAnyOrder(
            "Violating.unmarkedWrite",
            "Violating.unmarkedRead",
            "Violating.writeWithoutResponseEntity",
            "Violating.readWithoutTurnId",
            "Violating.writeWithoutRequestedBy",
            "Violating.noteReadWithoutScopeVariable",
            "Violating.noteWriteWithUnknownScopeVariable",
            "Violating.workspaceReadWithoutScopeVariable",
            "Violating.workspaceReadDeclaredNone",
            "Violating.noteWriteDeclaredNone",
            "Violating.projectReadDeclaredWorkspace",
            "Violating.perItemWriteWithScopeVariable",
        )
    }

    private fun violations(type: Class<*>): List<String> = type.declaredMethods.mapNotNull { method ->
        val mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping::class.java)
            ?: return@mapNotNull null
        val isRead = mapping.method.isNotEmpty() && mapping.method.all { it == RequestMethod.GET }
        val read = method.getAnnotation(AgentRead::class.java)
        val write = method.getAnnotation(ApprovedAgentWrite::class.java)
        val ok = if (isRead) {
            read != null && declares(method, "requestedBy", "turnId") &&
                scopeDeclared(method, read.scope, read.scopeVariable, perItem = false)
        } else {
            write != null &&
                ResponseEntity::class.java.isAssignableFrom(method.returnType) &&
                declares(method, "approvalId", "requestedBy") &&
                scopeDeclared(method, write.scope, write.scopeVariable, write.perItem)
        }
        if (ok) null else "${type.simpleName}.${method.name}"
    }

    private fun scopeDeclared(
        method: java.lang.reflect.Method,
        scope: AgentScopeTarget,
        variable: String,
        perItem: Boolean,
    ): Boolean {
        val names = parameterNames(method)
        val pathVariables = method.parameters.withIndex().mapNotNull { (i, parameter) ->
            parameter.getAnnotation(PathVariable::class.java)?.let {
                it.name.ifEmpty { it.value }.ifEmpty { names[i] }
            }
        }
        val scoped = scope !in setOf(AgentScopeTarget.WORKSPACE, AgentScopeTarget.NONE)
        if (!scoped && pathVariables.any { it in SCOPED_PATH_VARIABLES }) return false
        if (scope == AgentScopeTarget.NONE) return variable.isEmpty() && WORKSPACE_ID !in pathVariables
        if (perItem) return variable.isEmpty()
        if (scope == AgentScopeTarget.WORKSPACE && variable != WORKSPACE_ID) return false
        return variable in pathVariables
    }

    private fun declares(method: java.lang.reflect.Method, vararg names: String): Boolean {
        val parameterNames = parameterNames(method)
        val declared = method.parameters.withIndex().mapNotNull { (i, parameter) ->
            parameter.getAnnotation(RequestParam::class.java)?.let { it.name.ifEmpty { parameterNames[i] } }
        }
        return declared.containsAll(names.toList())
    }

    private fun parameterNames(method: java.lang.reflect.Method): List<String> =
        requireNotNull(DefaultParameterNameDiscoverer().getParameterNames(method)) { "매개변수 이름을 못 풉니다: $method" }
            .map { it.orEmpty() }

    @AgentApi
    class Violating {
        @PostMapping("/write")
        fun unmarkedWrite(): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @GetMapping("/read")
        fun unmarkedRead(): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @ApprovedAgentWrite(operation = AgentWriteOperation.NOTE_CREATE, scope = AgentScopeTarget.NONE)
        @RequestMapping("/any")
        fun writeWithoutResponseEntity(@RequestParam approvalId: String, @RequestParam requestedBy: String): String = ""

        @AgentRead(scope = AgentScopeTarget.NONE)
        @GetMapping("/no-turn")
        fun readWithoutTurnId(@RequestParam requestedBy: String): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @ApprovedAgentWrite(operation = AgentWriteOperation.NOTE_CREATE, scope = AgentScopeTarget.NONE)
        @PostMapping("/no-requester")
        fun writeWithoutRequestedBy(@RequestParam approvalId: String): ResponseEntity<Unit> =
            ResponseEntity.ok().build()

        @AgentRead(scope = AgentScopeTarget.NONE)
        @GetMapping("/ok")
        fun markedRead(@RequestParam requestedBy: String, @RequestParam turnId: String): ResponseEntity<Unit> =
            ResponseEntity.ok().build()

        @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
        @GetMapping("/notes/{noteId}")
        fun noteRead(
            @PathVariable noteId: String,
            @RequestParam requestedBy: String,
            @RequestParam turnId: String,
        ): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @AgentRead(scope = AgentScopeTarget.NOTE)
        @GetMapping("/notes/{noteId}/no-variable")
        fun noteReadWithoutScopeVariable(
            @PathVariable noteId: String,
            @RequestParam requestedBy: String,
            @RequestParam turnId: String,
        ): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @ApprovedAgentWrite(
            operation = AgentWriteOperation.NOTE_UPDATE,
            scope = AgentScopeTarget.NOTE,
            scopeVariable = "noteId",
        )
        @PostMapping("/notes/{id}/unknown-variable")
        fun noteWriteWithUnknownScopeVariable(
            @PathVariable id: String,
            @RequestParam approvalId: String,
            @RequestParam requestedBy: String,
        ): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @ApprovedAgentWrite(operation = AgentWriteOperation.NOTE_UPDATE, scope = AgentScopeTarget.NONE)
        @PostMapping("/notes/{noteId}/none")
        fun noteWriteDeclaredNone(
            @PathVariable noteId: String,
            @RequestParam approvalId: String,
            @RequestParam requestedBy: String,
        ): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @AgentRead(scope = AgentScopeTarget.WORKSPACE)
        @GetMapping("/workspaces/{workspaceId}/projects/{projectId}/listing")
        fun projectReadDeclaredWorkspace(
            @PathVariable workspaceId: String,
            @PathVariable projectId: String,
            @RequestParam requestedBy: String,
            @RequestParam turnId: String,
        ): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @ApprovedAgentWrite(
            operation = AgentWriteOperation.TASKS_BATCH_UPDATE,
            scope = AgentScopeTarget.TASK,
            scopeVariable = "workspaceId",
            perItem = true,
        )
        @PostMapping("/workspaces/{workspaceId}/batch")
        fun perItemWriteWithScopeVariable(
            @PathVariable workspaceId: String,
            @RequestParam approvalId: String,
            @RequestParam requestedBy: String,
        ): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @AgentRead(scope = AgentScopeTarget.WORKSPACE, scopeVariable = "workspaceId")
        @GetMapping("/workspaces/{workspaceId}/listing")
        fun workspaceRead(
            @PathVariable workspaceId: String,
            @RequestParam requestedBy: String,
            @RequestParam turnId: String,
        ): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @AgentRead(scope = AgentScopeTarget.WORKSPACE)
        @GetMapping("/workspaces/{workspaceId}/no-variable")
        fun workspaceReadWithoutScopeVariable(
            @PathVariable workspaceId: String,
            @RequestParam requestedBy: String,
            @RequestParam turnId: String,
        ): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @AgentRead(scope = AgentScopeTarget.NONE)
        @GetMapping("/workspaces/{workspaceId}/members")
        fun workspaceReadDeclaredNone(
            @PathVariable workspaceId: String,
            @RequestParam requestedBy: String,
            @RequestParam turnId: String,
        ): ResponseEntity<Unit> = ResponseEntity.ok().build()
    }

    private companion object {
        val SCOPED_PATH_VARIABLES = setOf("noteId", "projectId", "taskId")

        const val WORKSPACE_ID = "workspaceId"
    }
}
