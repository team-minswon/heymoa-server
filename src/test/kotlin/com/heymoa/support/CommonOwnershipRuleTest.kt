package com.heymoa.support

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * `common` 아래 모든 파일의 소속을 **분류표**(`boundary/common-ownership.txt`)로 고정한다. 로거를 선언한 클래스는 패키지를
 * 옮기지 않으므로 소속은 위치가 아니라 이 분류가 표시한다. 물리 모듈 이동은 후속 이슈다. Spring 컨텍스트 없이 소스 텍스트만 읽는다.
 *
 * 규칙은 넷이다.
 * - `common 소속 분류` — `common` 아래 파일이 표에 없거나, 표의 줄이 없는 파일을 가리키거나, 소속·소비자가 틀렸다.
 *   소속은 `shared`·`persistence`·`api`·`assembly` 하나이고 `assembly` 는 소비자(`api`·`realtime` …)를 적어야 한다
 * - `common 의 도메인 import` — 도메인 패키지를 import 하는 `common` 파일은 소속이 `api` 여야 한다. 전역 예외 핸들러가 모든
 *   도메인 예외를 import 하는 것과 보안 핸들러의 도메인 import 가 그 자리다. 그 밖의 소속(공용·영속·조립)은 도메인을 모른다
 * - `application 의 common.infra import` — `application` 은 `common.infra` 를 import 하지 않는다. 여러 소비자가 읽는 도구는
 *   `shared` 에 있다
 * - `인증 설정 위치` — 여러 곳이 읽는 `AuthProperties` 는 한 곳(`shared`)에 있고 api 소속 분류의 파일이 아니다
 */
class CommonOwnershipRuleTest :
    DescribeSpec({
        describe("규칙 자체는") {
            val table = mapOf(
                "infra/A.kt" to CommonRow("shared", "x"),
                "infra/B.kt" to CommonRow("assembly", "-"),
                "infra/Gone.kt" to CommonRow("assembly", "api,realtime"),
                "infra/C.kt" to CommonRow("bogus", "x"),
            )
            val files = listOf("infra/A.kt", "infra/B.kt", "infra/C.kt", "infra/New.kt")

            it("표에 없는 파일, 없는 파일의 줄, 틀린 소속, 소비자 없는 조립을 찾는다") {
                classificationProblems(files, table) shouldBe listOf(
                    "infra/B.kt: 조립 소속은 소비자를 적어야 합니다",
                    "infra/C.kt: 소속 bogus 는 shared·persistence·api·assembly 가 아닙니다",
                    "infra/Gone.kt: 표에 줄이 있는데 파일이 없습니다",
                    "infra/New.kt: 표에 없습니다",
                )
            }

            it("api 가 아닌 소속의 도메인 import 만 찾는다 — shared·common 은 도메인이 아니다") {
                val src = mapOf(
                    "infra/A.kt" to
                        "import com.heymoa.workspace.domain.W\nimport com.heymoa.shared.domain.BaseException",
                    "presentation/api/G.kt" to "import com.heymoa.workspace.domain.W",
                )
                val rows = mapOf(
                    "infra/A.kt" to CommonRow("shared", "x"),
                    "presentation/api/G.kt" to CommonRow("api", "x"),
                )
                domainImportViolations(src, rows) shouldBe listOf("infra/A.kt: com.heymoa.workspace.domain.W")
            }
        }

        val layout = RepoLayout.current
        val table = readCommonOwnership()
        val commonFiles = layout.moduleSources().filter { "/com/heymoa/common/" in it.file.invariantSeparatorsPath }
        val texts = commonFiles.associate {
            it.file.invariantSeparatorsPath.substringAfter("/com/heymoa/common/") to
                it.file.readText()
        }

        describe("common 소속 분류") {
            it("common 아래 모든 파일이 표에 있고 표에 남는 줄이 없다 — 규칙: common 소속 분류") {
                val problems = classificationProblems(texts.keys.toList(), table)

                withClue("[common 소속 분류] boundary/common-ownership.txt 를 고치세요:\n${problems.joinToString("\n")}") {
                    problems.shouldBeEmpty()
                }
            }

            it("realtime 소속 파일이 표에 없다 — 소속은 realtime-owned.txt 가 정한다") {
                val owned = readCommonList("boundary/realtime-owned.txt").map { it.substringBefore(' ') }.toSet()
                val clash = table.keys.filter { it.substringAfterLast('/') in owned }

                withClue("[common 소속 분류] realtime 소속 파일은 common 분류표에 두지 않습니다: $clash") { clash.shouldBeEmpty() }
            }
        }

        describe("common 의 도메인 import") {
            it("도메인 패키지를 import 하는 파일은 api 소속이다 — 규칙: common 의 도메인 import") {
                val fresh = domainImportViolations(texts, table).map { "[common 의 도메인 import] $it" }

                withClue(
                    "api 소속이 아닌 common 파일이 도메인을 import 합니다. 도메인 타입을 쓰는 코드는 소속을 api 로 두거나 " +
                        "타입을 shared 로 내리세요:\n${fresh.joinToString("\n")}",
                ) { fresh.shouldBeEmpty() }
            }
        }

        describe("application 의 common.infra import") {
            it("application 이 common.infra 를 import 하지 않는다 — 규칙: application 의 common.infra import") {
                val fresh = layout.moduleSources().filter { it.file.invariantSeparatorsPath.contains("/application/") }
                    .flatMap { s ->
                        s.file.readLines().filter { it.startsWith("import com.heymoa.common.infra") }
                            .map { "[application 의 common.infra import] ${s.file.name}: $it" }
                    }

                withClue(
                    "application 이 common.infra 를 직접 import 합니다. 공용 도구는 shared 에 있습니다:\n${fresh.joinToString("\n")}",
                ) { fresh.shouldBeEmpty() }
            }
        }

        describe("인증 설정 위치") {
            it("AuthProperties 가 shared 에 한 벌 있고 common 에 없다 — 규칙: 인증 설정 위치") {
                val declared = layout.moduleSources().map { it.file.invariantSeparatorsPath }
                    .filter { it.endsWith("/AuthProperties.kt") }

                declared.map { it.substringAfter("/kotlin/") } shouldBe
                    listOf("com/heymoa/shared/infra/AuthProperties.kt")
            }
        }
    })

private data class CommonRow(val ownership: String, val consumers: String)

private val OWNERSHIPS = setOf("shared", "persistence", "api", "assembly")
private val COMMON_IMPORT = Regex("^import\\s+(com\\.heymoa\\.(\\w+)\\.[\\w.*]+)", RegexOption.MULTILINE)

private fun classificationProblems(files: List<String>, table: Map<String, CommonRow>): List<String> = (
    files.filter { it !in table }.map { "$it: 표에 없습니다" } +
        table.keys.filter { it !in files }.map { "$it: 표에 줄이 있는데 파일이 없습니다" } +
        table.filter { (path, _) -> path in files }.mapNotNull { (path, row) ->
            when {
                row.ownership !in OWNERSHIPS -> "$path: 소속 ${row.ownership} 는 shared·persistence·api·assembly 가 아닙니다"
                row.ownership == "assembly" && row.consumers == "-" -> "$path: 조립 소속은 소비자를 적어야 합니다"
                else -> null
            }
        }
    ).sorted()

private fun domainImportViolations(sources: Map<String, String>, table: Map<String, CommonRow>): List<String> =
    sources.filter { (path, _) -> table[path]?.ownership != "api" }.flatMap { (path, text) ->
        COMMON_IMPORT.findAll(text).filter { it.groupValues[2] !in setOf("common", "shared") }
            .map { "$path: ${it.groupValues[1]}" }.toList()
    }.sorted()

private fun readCommonList(resource: String): List<String> {
    val stream = checkNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream(resource)) {
        "테스트 리소스 $resource 를 못 찾았습니다."
    }
    return stream.bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
}

/** 소속이 `api` 인 `common` 파일의 전체 이름. `presentation` 이 이것을 import 하는 것은 같은 api 소속 안의 어댑터라 infra 직접 의존이 아니다. */
internal fun commonApiAdapters(): Set<String> = readCommonOwnership().filterValues { it.ownership == "api" }.keys
    .mapTo(mutableSetOf()) { "com.heymoa.common." + it.removeSuffix(".kt").replace('/', '.') }

private fun readCommonOwnership(): Map<String, CommonRow> = readCommonList("boundary/common-ownership.txt").associate {
    val (path, ownership, consumers) = it.split(' ')
    path to CommonRow(ownership, consumers)
}
