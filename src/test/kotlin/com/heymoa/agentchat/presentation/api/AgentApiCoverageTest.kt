package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.type.filter.AnnotationTypeFilter
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RequestParam

/**
 * prefix 필터 대신 이 검사가 「승인 없는 에이전트 쓰기 경로」를 막는다. `@AgentApi` 클래스의 매핑은
 * GET 이면 [AgentRead], 그 밖이면 [ApprovedAgentWrite] 를 달고 `ResponseEntity` 를 돌려줘야 한다 —
 * 가드가 저장한 응답을 대신 돌려주려면 그 타입이어야 한다. 또 가드가 검증한 값을 컨트롤러가 그대로 서비스에 넘기도록
 * 읽기는 `requestedBy`·`turnId`, 쓰기는 `approvalId`·`requestedBy` 를 `@RequestParam` 으로 받아야 한다.
 *
 * 카드 범위 판정 대상(`scope`)은 애너테이션의 기본값 없는 인자라 빠지면 컴파일이 막는다. 여기서는 그 값을 담는다고 선언한
 * 경로 변수가 실제 `@PathVariable` 인지 본다 — 이름이 틀리면 가드가 값을 못 읽어 서비스 전에 500 으로 끊긴다.
 * `NOTE`·`PROJECT`·`TASK` 는 경로 변수가 있어야 하고(항목별 쓰기는 값이 항목에 있어 비운다), `WORKSPACE`·`NONE` 은 비운다.
 * 경로에 `noteId`·`projectId`·`taskId` 가 있으면 `WORKSPACE`·`NONE` 을 고를 수 없다 — 예외 목록은 두지 않는다.
 */
class AgentApiCoverageTest {
    @Test
    fun `에이전트 컨트롤러의 매핑은 전부 읽기나 승인한 쓰기로 표시돼 있다`() {
        val scanner = ClassPathScanningCandidateComponentProvider(false).apply {
            addIncludeFilter(AnnotationTypeFilter(AgentApi::class.java))
            // 아래의 일부러 틀린 컨트롤러는 빼고 훑는다
            addExcludeFilter { reader, _ ->
                reader.classMetadata.className.startsWith(AgentApiCoverageTest::class.java.name)
            }
        }
        val classes = scanner.findCandidateComponents("com.heymoa").map { Class.forName(it.beanClassName) }

        assertThat(classes).contains(AgentApiFixtureController::class.java)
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
            "Violating.workspaceReadWithScopeVariable",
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
        val pathVariables = method.parameters.mapNotNull { parameter ->
            parameter.getAnnotation(PathVariable::class.java)?.let {
                it.name.ifEmpty { it.value }.ifEmpty { parameter.name }
            }
        }
        val scoped = scope !in setOf(AgentScopeTarget.WORKSPACE, AgentScopeTarget.NONE)
        // 범위 자원을 경로로 가리키는 경로가 범위 판정을 건너뛰면 카드 밖 노트·프로젝트·할 일에 닿는다
        if (!scoped && pathVariables.any { it in SCOPED_PATH_VARIABLES }) return false
        if (!scoped || perItem) return variable.isEmpty()
        return variable in pathVariables
    }

    private fun declares(method: java.lang.reflect.Method, vararg names: String): Boolean {
        val declared = method.parameters.mapNotNull { parameter ->
            parameter.getAnnotation(RequestParam::class.java)?.let { it.name.ifEmpty { parameter.name } }
        }
        return declared.containsAll(names.toList())
    }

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
        fun workspaceReadWithScopeVariable(
            @PathVariable workspaceId: String,
            @RequestParam requestedBy: String,
            @RequestParam turnId: String,
        ): ResponseEntity<Unit> = ResponseEntity.ok().build()
    }

    private companion object {
        /** 카드 범위 안의 자원을 가리키는 경로 변수. 워크스페이스·알림 ID 는 범위와 무관하다. */
        val SCOPED_PATH_VARIABLES = setOf("noteId", "projectId", "taskId")
    }
}
