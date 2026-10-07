package com.heymoa.support

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * 모듈 의존은 컴파일이 막지만 **같은 모듈 안의 패키지 계층**은 컴파일이 못 막는다. 이 테스트가 그 계층 규칙을 소스의 import 줄로
 * 지킨다. 소스는 `RepoLayout` 이 모듈 선언에서 얻은 모든 모듈에서 읽으므로 어느 모듈에 위반 import 를 넣어도 걸린다.
 * Spring 컨텍스트 없이 소스 텍스트만 읽는다. 도메인 사이 import 는 `BoundaryRuleTest` 몫이다.
 *
 * 규칙은 셋이다.
 * - `계층 역방향 import` — `domain`·`application` 이 `presentation` 을 import 한다. 허용 목록이 없다
 * - `presentation 의 infra import` — `presentation` 이 `infra` 를 import 하는데 `boundary/presentation-infra-imports.txt` 에 없다.
 *   남은 줄은 모두 `같은-모듈-내(api|realtime)` 표시가 있어야 한다(APP-980). 소속은 `realtime-owned.txt` 와 맞아야 한다
 * - `공용 계층의 infra import` — `core` 모듈의 `domain`·`application` 이 `infra` 를 import 하는데
 *   `boundary/core-infra-imports.txt`(감사 기반 클래스처럼 I46 까지 남는 것)에 없다. 조립 모듈(루트)의 소스는 이 규칙을
 *   안 본다 — 아직 이동하지 않은 소스라 `application` 이 같은 도메인의 `infra` 를 부르는 것이 그대로 남아 있고, 그것은 파일이 모듈로
 *   갈릴 때 컴파일이 막는다. 줄은 **import 줄을 그대로** 읽으므로 KDoc 에서만 쓰는 import 도 센다
 *
 * 허용 목록은 줄이기만 하고 늘리지 않는다. `presentation-infra-imports` 는 소스에 없는 줄이 실패한다.
 */
class ModuleBoundaryRuleTest :
    DescribeSpec({
        describe("규칙 자체는") {
            val sources = listOf(
                MSrc("root", "com/heymoa/a/domain/D.kt", "import com.heymoa.a.presentation.api.R"),
                MSrc(
                    "api",
                    "com/heymoa/a/application/S.kt",
                    "import com.heymoa.b.presentation.ws.W\nimport com.heymoa.b.application.X",
                ),
                MSrc(
                    "api",
                    "com/heymoa/a/presentation/api/C.kt",
                    "import com.heymoa.a.infra.Props\nimport com.heymoa.a.application.S",
                ),
                MSrc("api", "com/heymoa/a/presentation/api/P.kt", "import com.heymoa.shared.infra.AProperties"),
                MSrc("core", "com/heymoa/a/application/H.kt", "import com.heymoa.a.infra.Metrics"),
                MSrc("core", "com/heymoa/a/domain/E.kt", "import com.heymoa.common.infra.persistence.AuditableEntity"),
                MSrc("core", "com/heymoa/a/infra/I.kt", "import com.heymoa.a.infra.Other"),
                MSrc("root", "com/heymoa/a/application/T.kt", "import com.heymoa.a.infra.Metrics"),
            )

            it("domain·application 이 presentation 을 import 하면 어느 모듈에서든 찾는다") {
                layerViolations(sources).map { it.path } shouldBe listOf(
                    "com/heymoa/a/application/S.kt",
                    "com/heymoa/a/domain/D.kt",
                )
            }

            it("presentation 의 infra import 를 찾는다 — shared 의 infra 는 공용 계층이라 세지 않는다") {
                presentationInfraImports(sources, emptySet()).map { it.key } shouldBe
                    listOf("com/heymoa/a/presentation/api/C.kt com.heymoa.a.infra.Props")
            }

            it("common/presentation 이 api 소속 common 파일을 import 하는 것은 세지 않는다") {
                val adapter = "com.heymoa.common.infra.http.Interceptor"
                val common = MSrc("root", "com/heymoa/common/presentation/api/S.kt", "import $adapter")
                val other = MSrc("root", "com/heymoa/a/presentation/api/S.kt", "import $adapter")

                presentationInfraImports(listOf(common, other), setOf(adapter)).map { it.path } shouldBe
                    listOf("com/heymoa/a/presentation/api/S.kt")
            }

            it("공용 계층 domain·application 의 infra import 만 찾는다 — 조립 모듈과 infra 안은 안 본다") {
                coreInfraImports(sources).map { it.import } shouldBe
                    listOf("com.heymoa.a.infra.Metrics", "com.heymoa.common.infra.persistence.AuditableEntity")
            }
        }

        val sources = RepoLayout.current.moduleSources().map {
            MSrc(it.module, it.file.invariantSeparatorsPath.substringAfter("/kotlin/"), it.file.readText())
        }

        describe("계층 역방향 import") {
            it("domain·application 이 presentation 을 import 하지 않는다 — 규칙: 계층 역방향 import") {
                val fresh = layerViolations(sources).flatMap { s ->
                    s.imports().filter { it.layer == "presentation" }.map {
                        "[계층 역방향 import] ${s.path} (모듈 ${s.module}): ${it.name}"
                    }
                }

                val msg = "domain·application 은 presentation 을 모릅니다. 의존을 뒤집으세요(허용 목록이 없습니다):"
                withClue("$msg\n${fresh.joinToString("\n")}") { fresh.shouldBeEmpty() }
            }
        }

        describe("presentation 의 infra import") {
            val allowed = readEntries("boundary/presentation-infra-imports.txt") {
                it.split(' ').take(2).joinToString(" ")
            }
            val actual = presentationInfraImports(sources).associateBy { it.key }

            it("허용 목록 밖에 새 import 가 없다 — 규칙: presentation 의 infra import") {
                val fresh = actual.filterKeys { it !in allowed }.values.map {
                    "[presentation 의 infra import] ${it.path} (모듈 ${it.module}): ${it.import}"
                }

                val msg = "presentation 이 infra 를 직접 import 합니다. 포트나 같은 모듈의 어댑터로 바꾸세요(목록을 늘리지 않습니다):"
                withClue("$msg\n${fresh.joinToString("\n")}") { fresh.shouldBeEmpty() }
            }

            it("남은 항목은 모두 같은 모듈 내 표시가 있고 소속이 realtime-owned 와 맞다 — 규칙: 같은 모듈 내 표시") {
                val realtime = readEntries("boundary/realtime-owned.txt") { it }
                val rows = readEntries("boundary/presentation-infra-imports.txt") { it }.map { it.split(' ') }
                val wrong = rows.filter { (file, import, mark) ->
                    val owner = if (file.substringAfterLast('/') in realtime) "realtime" else "api"
                    val type = import.split('.').first { it.first().isUpperCase() }
                    val target = if ("$type.kt" in realtime) "realtime" else "api"
                    mark != "같은-모듈-내($owner)" || owner != target
                }.map { it.joinToString(" ") }

                val msg = "[같은 모듈 내 표시 없음·소속 불일치] 끊거나 `같은-모듈-내(api|realtime)` 로 표시하세요:"
                withClue("$msg\n${wrong.joinToString("\n")}") { wrong.shouldBeEmpty() }
            }

            it("허용 목록의 항목이 모두 실제로 있다 — 해소했으면 줄을 지운다") {
                val gone = allowed.filter { it !in actual }

                val msg = "[허용 목록 낡은 항목] 소스에 없는 import 입니다. boundary/presentation-infra-imports.txt 에서 지우세요:"
                withClue("$msg\n${gone.joinToString("\n")}") { gone.shouldBeEmpty() }
            }
        }

        describe("공용 계층의 infra import") {
            val allowed = readEntries("boundary/core-infra-imports.txt") { it.substringBefore(' ') }

            it("core 의 domain·application 이 허용 목록 밖의 infra 를 import 하지 않는다 — 규칙: 공용 계층의 infra import") {
                val fresh = coreInfraImports(sources).filter { it.import !in allowed }.map {
                    "[공용 계층의 infra import] ${it.path} (모듈 core): ${it.import}"
                }

                withClue("공용 계층은 infra 를 모릅니다. 포트로 바꾸세요(목록을 늘리지 않습니다):\n${fresh.joinToString("\n")}") {
                    fresh.shouldBeEmpty()
                }
            }
        }
    })

private const val CORE_MODULE = "core"
private val MODULE_IMPORT = Regex("^import\\s+(com\\.heymoa\\.\\w+\\.(\\w+)\\.[\\w.*]+)", RegexOption.MULTILINE)

private data class Imp(val name: String, val layer: String) {
    /** 도메인의 infra 어댑터. `shared` 는 모든 도메인이 쓰는 공용 계층이라 그 `infra`(설정 Properties·실행기 이름)는 막을 대상이 아니다. */
    val isInfra: Boolean get() = layer == "infra" && !name.startsWith("com.heymoa.shared.")
}

private data class MSrc(val module: String, val path: String, val text: String) {
    /** 이 파일이 속한 계층: `com/heymoa/<도메인>/<계층>/…` 의 계층. 도메인 바로 아래 파일은 null. */
    val layer: String? get() = path.split('/').takeIf { it.size >= 5 }?.get(3)

    fun imports(): List<Imp> = MODULE_IMPORT.findAll(text).map { Imp(it.groupValues[1], it.groupValues[2]) }.toList()
}

private data class Found(val module: String, val path: String, val import: String) {
    val key get() = "$path $import"
}

private fun layerViolations(sources: List<MSrc>): List<MSrc> = sources.filter { s ->
    s.layer in setOf("domain", "application") && s.imports().any { it.layer == "presentation" }
}.sortedBy { it.path }

/**
 * [apiAdapters] 는 api 소속으로 분류된 `common` 파일(`CommonOwnershipRuleTest`)이다. `common/presentation` 이 그것을 import 하는 것은
 * 같은 api 소속 안이라 세지 않는다.
 */
private fun presentationInfraImports(sources: List<MSrc>, apiAdapters: Set<String> = commonApiAdapters()): List<Found> =
    sources.filter { it.layer == "presentation" }
        .flatMap { s ->
            s.imports().filter { it.isInfra }
                .filterNot { s.path.startsWith("com/heymoa/common/presentation/") && it.name in apiAdapters }
                .map { Found(s.module, s.path, it.name) }
        }
        .sortedBy { it.key }

private fun coreInfraImports(sources: List<MSrc>): List<Found> =
    sources.filter { it.module == CORE_MODULE && it.layer in setOf("domain", "application") }
        .flatMap { s -> s.imports().filter { it.isInfra }.map { Found(s.module, s.path, it.name) } }
        .sortedBy { it.import }

private fun readEntries(resource: String, key: (String) -> String): Set<String> {
    val stream = checkNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream(resource)) {
        "테스트 리소스 $resource 를 못 찾았습니다."
    }
    return stream.bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        .map(key).toSet()
}
