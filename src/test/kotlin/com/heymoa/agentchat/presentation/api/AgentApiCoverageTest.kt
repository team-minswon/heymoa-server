package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.domain.AgentWriteOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.type.filter.AnnotationTypeFilter
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RequestParam

/**
 * prefix 필터 대신 이 검사가 「승인 없는 에이전트 쓰기 경로」를 막는다. `@AgentApi` 클래스의 매핑은
 * GET 이면 [AgentRead], 그 밖이면 [ApprovedAgentWrite] 를 달고 `ResponseEntity` 를 돌려줘야 한다 —
 * 가드가 저장한 응답을 대신 돌려주려면 그 타입이어야 한다. 또 가드가 검증한 값을 컨트롤러가 그대로 서비스에 넘기도록
 * 읽기는 `requestedBy`·`turnId`, 쓰기는 `approvalId`·`requestedBy` 를 `@RequestParam` 으로 받아야 한다.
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
        )
    }

    private fun violations(type: Class<*>): List<String> = type.declaredMethods.mapNotNull { method ->
        val mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping::class.java)
            ?: return@mapNotNull null
        val isRead = mapping.method.isNotEmpty() && mapping.method.all { it == RequestMethod.GET }
        val ok = if (isRead) {
            method.isAnnotationPresent(AgentRead::class.java) && declares(method, "requestedBy", "turnId")
        } else {
            method.isAnnotationPresent(ApprovedAgentWrite::class.java) &&
                ResponseEntity::class.java.isAssignableFrom(method.returnType) &&
                declares(method, "approvalId", "requestedBy")
        }
        if (ok) null else "${type.simpleName}.${method.name}"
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

        @ApprovedAgentWrite(operation = AgentWriteOperation.NOTE_CREATE)
        @RequestMapping("/any")
        fun writeWithoutResponseEntity(@RequestParam approvalId: String, @RequestParam requestedBy: String): String = ""

        @AgentRead
        @GetMapping("/no-turn")
        fun readWithoutTurnId(@RequestParam requestedBy: String): ResponseEntity<Unit> = ResponseEntity.ok().build()

        @ApprovedAgentWrite(operation = AgentWriteOperation.NOTE_CREATE)
        @PostMapping("/no-requester")
        fun writeWithoutRequestedBy(@RequestParam approvalId: String): ResponseEntity<Unit> =
            ResponseEntity.ok().build()

        @AgentRead
        @GetMapping("/ok")
        fun markedRead(@RequestParam requestedBy: String, @RequestParam turnId: String): ResponseEntity<Unit> =
            ResponseEntity.ok().build()
    }
}
