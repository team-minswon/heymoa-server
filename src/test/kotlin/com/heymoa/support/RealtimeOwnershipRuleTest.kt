package com.heymoa.support

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * realtime 소속 파일을 **목록**으로 고정하고 소스 텍스트로 지킨다. 모듈이 갈리면 `api` 쪽이 realtime 을 import 하거나
 * realtime 이 api·분석·프로젝트 같은 곳을 import 하는 것을 컴파일이 막지만, 그 전에는 이 테스트가 같은 선을 긋는다.
 * Spring 컨텍스트 없이 소스 텍스트만 읽는다. 이 목록과 테스트는 I31 이 realtime 소속 파일을 모듈로 옮길 때 철거한다.
 *
 * 규칙은 셋이다.
 * - `realtime 소속 목록` — `boundary/realtime-owned.txt` 의 항목이 모두 실제 파일(단순 이름 하나에 파일 하나)이다
 * - `realtime 소속 침범` — 목록에 없는 파일이 목록의 파일을 import 하거나 **이름으로** 참조한다
 * - `realtime 금지 의존` — 소속 파일과 커널 파일의 import 가 금지 패키지나 api 소속 파일을 가리키는데
 *   `boundary/realtime-violations.txt` 에 없다
 *
 * ## 커널
 * realtime 소속 파일의 참조 폐포에서 소속 파일을 뺀 것이다. I60 이 core 로 먼저 옮기는 대상이고, 이 테스트가 계산해
 * 표준 출력과 `build/boundary/realtime-kernel.txt` 에 남긴다. 금지 대상(위 규칙의 금지 패키지·api 소속)은 폐포가 따라가지
 * 않는다 — 그 간선은 허용 목록에 적힌 위반이고 끊은 뒤에야 커널에 든다. 손으로 목록을 유지하지 않는 이유는 병행 이슈가
 * 병합될 때마다 어긋나기 때문이다.
 *
 * ## 참조
 * import 줄 + **같은 패키지·와일드카드 import·전체 이름 표기로 쓴 이름**이다. 주석(KDoc 포함)은 읽지 않는다 — 컴파일 의존이
 * 아니다. 이름은 최상위 선언(class·interface·object·typealias·fun·val·var)이고 멤버·타입 추론으로만 생기는 의존은 못 본다.
 */
class RealtimeOwnershipRuleTest :
    DescribeSpec({
        describe("규칙 자체는") {
            val sources = listOf(
                RtSrc.of("com/heymoa/a/application/Svc.kt", "package com.heymoa.a.application\nclass Svc(h: Handler)"),
                RtSrc.of(
                    "com/heymoa/a/application/Handler.kt",
                    "package com.heymoa.a.application\nimport com.heymoa.a.domain.Kernel\nclass Handler(k: Kernel)",
                ),
                RtSrc.of("com/heymoa/a/domain/Kernel.kt", "package com.heymoa.a.domain\nclass Kernel"),
                RtSrc.of(
                    "com/heymoa/b/presentation/B.kt",
                    "package com.heymoa.b.presentation\nimport com.heymoa.a.application.Handler\nclass B",
                ),
                RtSrc.of(
                    "com/heymoa/b/presentation/C.kt",
                    "package com.heymoa.b.presentation\n// Handler 는 주석에서만 쓴다\nclass C",
                ),
                RtSrc.of(
                    "com/heymoa/a/application/Api.kt",
                    "package com.heymoa.a.application\nimport com.heymoa.analysis.presentation.api.dto.R\nclass Api",
                ),
            )
            val graph = referenceGraph(sources)
            val owned = setOf("com/heymoa/a/application/Handler.kt", "com/heymoa/a/application/Api.kt")

            it("목록 밖 파일이 목록의 파일을 import 하거나 이름으로 참조하면 찾는다 — 주석 속 이름은 안 센다") {
                intrusions(graph, owned) shouldBe listOf(
                    "com/heymoa/a/application/Svc.kt" to "com/heymoa/a/application/Handler.kt",
                    "com/heymoa/b/presentation/B.kt" to "com/heymoa/a/application/Handler.kt",
                )
            }

            it("커널은 소속 파일의 참조 폐포에서 소속 파일을 뺀 것이다") {
                kernel(graph, owned) shouldBe setOf("com/heymoa/a/domain/Kernel.kt")
            }

            it("금지 패키지나 api 소속 import 를 찾는다") {
                forbiddenImports(sources, owned) shouldBe listOf(
                    "com/heymoa/a/application/Api.kt com.heymoa.analysis.presentation.api.dto.R",
                )
            }
        }

        val sources = RepoLayout.current.kotlinSources().map {
            RtSrc.of(it.invariantSeparatorsPath.substringAfter("/kotlin/"), it.readText())
        }
        val graph = referenceGraph(sources)
        val ownedNames = readRealtimeList("boundary/realtime-owned.txt").map { it.substringBefore(' ') }
        val owned = sources.map { it.path }.filter { it.substringAfterLast('/') in ownedNames }.toSet()
        val kernel = kernel(graph, owned)

        describe("realtime 소속 목록") {
            it("모든 항목이 실제 파일이고 단순 이름이 겹치지 않는다 — 규칙: realtime 소속 목록") {
                val problems = ownedNames.filter { n -> sources.count { it.path.substringAfterLast('/') == n } != 1 }

                withClue("[realtime 소속 목록] 파일이 없거나 이름이 겹치는 항목입니다. boundary/realtime-owned.txt 를 고치세요: $problems") {
                    problems.shouldBeEmpty()
                }
            }

            it("목록 밖 파일이 목록의 파일을 import 하거나 이름으로 참조하지 않는다 — 규칙: realtime 소속 침범") {
                val fresh = intrusions(graph, owned).map {
                    "[realtime 소속 침범] ${it.first}: ${it.second.substringAfterLast('/')} 를 import 하거나 이름으로 참조합니다"
                }

                withClue(
                    "realtime 소속이 아닌 파일이 소속 파일을 씁니다. 참조를 끊거나 그 파일을 공용(목록 밖)으로 내리세요:\n" +
                        fresh.joinToString("\n"),
                ) { fresh.shouldBeEmpty() }
            }
        }

        describe("realtime 금지 의존") {
            val allowed = readRealtimeList("boundary/realtime-violations.txt")
                .map { it.split(' ').take(2).joinToString(" ") }.toSet()
            val actual = forbiddenImports(sources, owned + kernel)

            it("허용 목록 밖에 새 금지 import 가 없다 — 규칙: realtime 금지 의존") {
                val fresh = actual.filter { it !in allowed }.map { "[realtime 금지 의존] $it" }

                withClue(
                    "realtime 소속·커널 파일이 금지 패키지나 api 소속 파일을 import 합니다(목록을 늘리지 않습니다):\n" +
                        fresh.joinToString("\n"),
                ) { fresh.shouldBeEmpty() }
            }

            it("허용 목록의 항목이 모두 실제로 있다 — 해소했으면 줄을 지운다") {
                val gone = allowed.filter { it !in actual }

                withClue(
                    "[허용 목록 낡은 항목] 소스에 없는 import 입니다. boundary/realtime-violations.txt 에서 지우세요:\n" +
                        gone.joinToString("\n"),
                ) { gone.shouldBeEmpty() }
            }
        }

        describe("커널 목록") {
            it("계산해 출력한다 — I60 이 옮기는 대상") {
                val lines = kernel.sorted()
                println("[realtime 커널] ${lines.size}개\n" + lines.joinToString("\n"))
                RepoLayout.current.root.resolve("build/boundary").toFile().apply { mkdirs() }
                    .resolve("realtime-kernel.txt").writeText(lines.joinToString("\n", postfix = "\n"))
                lines.isNotEmpty() shouldBe true
            }
        }
    })

private const val RT_ROOT = "com/heymoa/"

/** 소속 판정이 따라가지 않는 도메인. realtime 이 알면 안 된다. */
private val FORBIDDEN_DOMAINS = setOf(
    "analysis",
    "project",
    "proposal",
    "diarization",
    "auth",
    "integration",
    "agentchat",
    "agentcontext",
    "agentdelegation",
)
private val RT_IMPORT = Regex("^import\\s+([\\w.*]+)", RegexOption.MULTILINE)
private val RT_PACKAGE = Regex("^package\\s+([\\w.]+)", RegexOption.MULTILINE)
private val RT_TOKEN = Regex("\\b[A-Za-z_]\\w*\\b")
private val RT_FQ = Regex("\\bcom\\.heymoa\\.([a-z.]+)\\.([A-Za-z_]\\w*)")
private val RT_TYPE_DECL = Regex(
    "^(?:@\\w+(?:\\([^)]*\\))?\\s+)*" +
        "(?:(?:public|internal|data|sealed|enum|annotation|abstract|open|value|inline|fun)\\s+)*" +
        "(?:class|interface|object|typealias)\\s+(\\w+)",
    RegexOption.MULTILINE,
)
private val RT_VALUE_DECL = Regex(
    "^(?:(?:public|internal|const|inline|suspend|operator)\\s+)*" +
        "(?:fun|val|var)\\s+(?:<[^>]*>\\s*)?(?:[\\w.<>?, ]+\\.)?(\\w+)",
    RegexOption.MULTILINE,
)

private class RtSrc(
    val path: String,
    val pkg: String,
    val imports: List<String>,
    val body: String,
    val declared: Set<String>,
) {
    companion object {
        fun of(path: String, text: String): RtSrc {
            val code = text.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
                .replace(Regex("(?<!:)//[^\\n]*"), "")
            return RtSrc(
                path = path,
                pkg = RT_PACKAGE.find(code)?.groupValues?.get(1).orEmpty(),
                imports = RT_IMPORT.findAll(code).map { it.groupValues[1] }.toList(),
                body = code.lines().filterNot { it.startsWith("import ") || it.startsWith("package ") }
                    .joinToString("\n"),
                declared = (RT_TYPE_DECL.findAll(code) + RT_VALUE_DECL.findAll(code)).map { it.groupValues[1] }.toSet(),
            )
        }
    }
}

/** 파일 → 그 파일이 import 하거나 이름으로 쓰는 다른 파일. */
private fun referenceGraph(sources: List<RtSrc>): Map<String, Set<String>> {
    val declarations = mutableMapOf<Pair<String, String>, MutableSet<String>>()
    sources.forEach { s -> s.declared.forEach { declarations.getOrPut(s.pkg to it) { mutableSetOf() }.add(s.path) } }

    fun declaredIn(pkg: String, name: String): Set<String> = declarations[pkg to name].orEmpty()

    return sources.associate { s ->
        val found = mutableSetOf<String>()
        val explicit = mutableSetOf<String>()
        val wildcards = mutableListOf<String>()
        s.imports.forEach { import ->
            if (import.endsWith(".*")) {
                wildcards += import.removeSuffix(".*")
                return@forEach
            }
            val parts = import.split('.')
            explicit += parts.last()
            // 패키지는 소문자 마디, 첫 선언 이름(멤버 import 면 바깥 클래스·함수)까지 잘라 찾는다
            for (k in 1 until parts.size) {
                val pkg = parts.take(k).joinToString(".")
                if (declarations.containsKey(pkg to parts[k])) {
                    found += declaredIn(pkg, parts[k])
                    break
                }
                if (parts[k].first().isUpperCase()) break
            }
        }
        RT_FQ.findAll(s.body).forEach { found += declaredIn("com.heymoa.${it.groupValues[1]}", it.groupValues[2]) }
        RT_TOKEN.findAll(s.body).map { it.value }.toSet().filter { it !in explicit }.forEach { token ->
            found += declaredIn(s.pkg, token)
            wildcards.forEach { found += declaredIn(it, token) }
        }
        s.path to (found - s.path)
    }
}

private fun domainOf(path: String) = path.removePrefix(RT_ROOT).takeIf { it.contains('/') }?.substringBefore('/')

/** realtime 이 알면 안 되는 파일: 금지 도메인, REST 컨트롤러·응답 DTO(`presentation/api`), 프레젠테이션 공용. */
private fun forbiddenTarget(path: String) = domainOf(path) in FORBIDDEN_DOMAINS ||
    "/presentation/api/" in path || path.startsWith("${RT_ROOT}common/presentation/")

private fun forbiddenImport(import: String) =
    import.removePrefix("com.heymoa.").substringBefore('.') in FORBIDDEN_DOMAINS ||
        ".presentation.api." in import || import.startsWith("com.heymoa.common.presentation.")

/** 소속 밖 파일이 소속 파일을 쓰는 (쓰는 쪽, 소속 파일) 쌍. */
private fun intrusions(graph: Map<String, Set<String>>, owned: Set<String>): List<Pair<String, String>> =
    graph.filterKeys { it !in owned }.flatMap { (path, targets) -> targets.filter { it in owned }.map { path to it } }
        .sortedWith(compareBy({ it.first }, { it.second }))

/** 소속 파일의 참조 폐포에서 소속 파일과 금지 대상을 뺀 것. */
private fun kernel(graph: Map<String, Set<String>>, owned: Set<String>): Set<String> {
    val seen = owned.toMutableSet()
    val stack = ArrayDeque(owned)
    while (stack.isNotEmpty()) {
        graph[stack.removeLast()].orEmpty().filter { it !in seen && !forbiddenTarget(it) }.forEach {
            seen += it
            stack += it
        }
    }
    return seen - owned
}

/** 소속·커널 파일의 import 중 금지 대상을 가리키는 `<파일> <import>`. */
private fun forbiddenImports(sources: List<RtSrc>, inside: Set<String>): List<String> =
    sources.filter { it.path in inside }
        .flatMap { s -> s.imports.filter(::forbiddenImport).map { "${s.path} $it" } }.sorted()

private fun readRealtimeList(resource: String): List<String> {
    val stream = checkNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream(resource)) {
        "테스트 리소스 $resource 를 못 찾았습니다."
    }
    return stream.bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
}
