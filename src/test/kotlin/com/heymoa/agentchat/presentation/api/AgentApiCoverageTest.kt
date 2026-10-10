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

/**
 * prefix 필터 대신 이 검사가 「승인 없는 에이전트 쓰기 경로」를 막습니다. `@AgentApi` 클래스의 매핑은
 * GET 이면 [AgentRead], 그 밖이면 [ApprovedAgentWrite] 를 달고 `ResponseEntity` 를 돌려줘야 합니다 —
 * 가드가 저장한 응답을 대신 돌려주려면 그 타입이어야 합니다. 또 가드가 검증한 값을 컨트롤러가 그대로 서비스에 넘기도록
 * 읽기는 `requestedBy`·`turnId`, 쓰기는 `approvalId`·`requestedBy` 를 `@RequestParam` 으로 받아야 합니다.
 *
 * 판정 대상(`scope`)은 애너테이션의 기본값 없는 인자라 빠지면 컴파일이 막습니다. 여기서는 그 값을 담는다고 선언한
 * 경로 변수가 실제 `@PathVariable` 인지 봅니다 — 이름이 틀리면 가드가 값을 못 읽어 서비스 전에 500 으로 끊깁니다.
 * `NONE` 밖은 경로 변수가 있어야 하고(`WORKSPACE` 는 `workspaceId`, 항목별 쓰기는 값이 항목에 있어 비웁니다), `NONE` 은 비웁니다.
 * 경로에 `noteId`·`projectId`·`taskId` 가 있으면 `WORKSPACE`·`NONE` 을, `workspaceId` 가 있으면 `NONE` 을 고를 수 없습니다 —
 * 대화 워크스페이스 판정을 건너뛰면 다른 워크스페이스의 자원에 닿습니다. 예외 목록은 두지 않습니다.
 */
class AgentApiCoverageTest {
    @Test
    fun `에이전트 컨트롤러의 매핑은 전부 읽기나 승인한 쓰기로 표시돼 있다`() {
        val scanner = ClassPathScanningCandidateComponentProvider(false).apply {
            addIncludeFilter(AnnotationTypeFilter(AgentApi::class.java))
            // 아래의 일부러 틀린 컨트롤러는 빼고 훑습니다
            addExcludeFilter { reader, _ ->
                reader.classMetadata.className.startsWith(AgentApiCoverageTest::class.java.name)
            }
        }
        val classes = scanner.findCandidateComponents("com.heymoa").map { Class.forName(it.beanClassName) }

        // api 모듈의 실제 컨트롤러까지 훑었는지 봅니다 — 훑기가 비면 아래 검사가 헛돕니다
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
        // 범위 자원을 경로로 가리키는 경로가 범위 판정을 건너뛰면 카드 밖 노트·프로젝트·할 일에 닿습니다
        if (!scoped && pathVariables.any { it in SCOPED_PATH_VARIABLES }) return false
        // 워크스페이스를 경로로 가리키는 경로가 판정을 건너뛰면 대화 밖 워크스페이스에 닿습니다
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

    /**
     * 이름을 스프링이 바인딩할 때와 같은 방식으로 풉니다. `Parameter.name` 은 `-java-parameters` 로 컴파일한 모듈(부트
     * 플러그인을 단 루트)에서만 실제 이름이고, api 모듈 컨트롤러에서는 `arg0` 입니다 — 스프링은 코틀린 메타데이터로 풉니다.
     */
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
        /** 카드 범위 안의 자원을 가리키는 경로 변수. 워크스페이스·알림 ID 는 범위와 무관합니다. */
        val SCOPED_PATH_VARIABLES = setOf("noteId", "projectId", "taskId")

        /** 대화 워크스페이스와 맞대는 경로 변수입니다. `WORKSPACE` 대상은 이것을 가리킵니다. */
        const val WORKSPACE_ID = "workspaceId"
    }
}
