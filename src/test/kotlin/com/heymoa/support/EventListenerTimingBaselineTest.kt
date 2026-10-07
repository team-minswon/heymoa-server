package com.heymoa.support

import io.kotest.assertions.fail
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

/**
 * 이벤트 리스너의 처리 시점을 기준 목록(`baseline/event-listener-timing.txt`)과 맞댄다 (APP-969).
 *
 * 어노테이션 종류만 바뀌어도 처리 시점이 바뀐다. `@EventListener` 를 `@TransactionalEventListener` 로 바꾸면
 * 같은 트랜잭션에서 돌던 일이 커밋 뒤로 밀려 탈퇴와 권한 회수 사이에 창이 생기는데, 컴파일도 기존 시험도 모른다.
 * 키는 리스너와 이벤트의 **단순 이름**이라 이벤트 타입이나 파일을 모듈로 옮겨도 같은 목록이 나와야 한다.
 *
 * **기준을 갱신하는 규칙.** 이 시험이 실패하면 기준 줄을 고쳐 통과시키기 전에 바뀐 처리 시점이 의도인지 먼저 정한다.
 * 의도라면 같은 PR 에서 기준 줄을 고치고 `order`(순서)·`retry`(재시도) 판단과 사유를 같이 다시 적는다. 동기 리스너를
 * 더하면 롤백 시 함께 사라지는지 보는 통합 시험도 더한다. 의도가 아니면 소스를 되돌린다.
 */
class EventListenerTimingBaselineTest :
    DescribeSpec({
        val files = RepoLayout.current.kotlinSources()
        val scan = EventTimingScanner.scan(files)
        val baseline = EventTimingBaseline.load()

        describe("이벤트 리스너 처리 시점은") {
            it("소스와 기준에서 모두 읽힌다 — 빈 입력으로 통과하지 않는다") {
                scan.listeners.isNotEmpty() shouldBe true
                scan.sites.isNotEmpty() shouldBe true
                baseline.listeners.isNotEmpty() shouldBe true
            }

            it("리스너마다 기준과 같다") {
                val problems = EventTimingBaseline.diffListeners(
                    baseline.listeners,
                    scan.listeners.associate { it.key to it.timing },
                )

                if (problems.isNotEmpty()) fail(problems.joinToString("\n", "\n"))
            }

            it("발행 지점·직접 afterCommit·registerSynchronization 이 기준과 같다") {
                val problems = EventTimingBaseline.diffSites(baseline.sites, scan.sites)

                if (problems.isNotEmpty()) fail(problems.joinToString("\n", "\n"))
            }

            it("트랜잭션을 선언하지 않은 발행 지점과 직접 afterCommit 은 사유가 적혀 있다") {
                val missing = baseline.sites.filter {
                    it.contains("UNDECLARED") &&
                        !it.contains(Regex("UNDECLARED\\(.+\\)"))
                }

                missing shouldBe emptyList()
            }

            it("리스너가 둘 이상인 이벤트마다 실행 순서와 영향 판단이 있다") {
                val problems = EventTimingBaseline.diffOrders(baseline.orders, scan)

                if (problems.isNotEmpty()) fail(problems.joinToString("\n", "\n"))
            }

            it("커밋 뒤·비동기 리스너마다 실패 시 재시도 경로가 있고 그 경로가 실제로 있다") {
                val problems = EventTimingBaseline.diffRetries(baseline.retries, scan, files)

                if (problems.isNotEmpty()) fail(problems.joinToString("\n", "\n"))
            }
        }

        describe("기준과 다를 때의 실패 출력은") {
            it("리스너 이름과 기준 처리 시점과 실제 처리 시점을 담는다") {
                val problems = EventTimingBaseline.diffListeners(
                    mapOf("OrderListener | OrderPlacedEvent" to "SYNC"),
                    mapOf("OrderListener | OrderPlacedEvent" to "AFTER_COMMIT"),
                )

                problems.single().let {
                    it.contains("OrderListener") shouldBe true
                    it.contains("OrderPlacedEvent") shouldBe true
                    it.contains("기준 처리 시점=SYNC") shouldBe true
                    it.contains("실제 처리 시점=AFTER_COMMIT") shouldBe true
                }
            }

            it("기준에 없는 새 리스너와 소스에서 사라진 리스너도 이름을 담는다") {
                val problems = EventTimingBaseline.diffListeners(
                    mapOf("Gone | GoneEvent" to "SYNC"),
                    mapOf("Added | AddedEvent" to "SYNC"),
                )

                problems.any { it.contains("Added") && it.contains("기준에 없는") } shouldBe true
                problems.any { it.contains("Gone") && it.contains("소스에 없습니다") } shouldBe true
            }
        }
    })

/** 기준 파일을 읽고 소스에서 읽은 값과 맞대는 함수들. 시험 본문과 분리해 실패 출력만 따로 시험한다. */
object EventTimingBaseline {
    class Baseline(
        val listeners: Map<String, String>,
        val sites: List<String>,
        val orders: Map<String, List<String>>,
        val retries: Map<String, List<String>>,
    )

    private const val RESOURCE = "/baseline/event-listener-timing.txt"

    fun load(): Baseline {
        val text = checkNotNull(EventTimingBaseline::class.java.getResource(RESOURCE)) {
            "기준 파일 $RESOURCE 를 클래스패스에서 못 찾았습니다."
        }.readText()
        val rows = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { row -> row.split(" | ").map { it.trim() } }
        val listeners = rows.filter { it[0] == "listener" }.associate { "${it[1]} | ${it[2]}" to it[3] }
        val sites = rows.filter { it[0] in SITE_KINDS }.map { it.joinToString(" | ") }
        val orders = rows.filter { it[0] == "order" }.associate { it[1] to it.drop(2) }
        val retries = rows.filter { it[0] == "retry" }.associate { "${it[1]} | ${it[2]}" to it.drop(3) }
        return Baseline(listeners, sites, orders, retries)
    }

    private val SITE_KINDS = setOf("publish", "afterCommit", "sync-register", "async-enable")

    fun diffListeners(baseline: Map<String, String>, actual: Map<String, String>): List<String> {
        val problems = mutableListOf<String>()
        (baseline.keys + actual.keys).sorted().forEach { key ->
            val expected = baseline[key]
            val now = actual[key]
            val (listener, event) = key.split(" | ")
            when {
                expected == null ->
                    problems += "리스너 $listener (이벤트 $event): 기준에 없는 새 리스너입니다. 실제 처리 시점=$now. " +
                        "의도한 것이면 기준에 줄을 더하고 order·retry 판단을 같이 적습니다"

                now == null ->
                    problems += "리스너 $listener (이벤트 $event): 기준에는 있으나 소스에 없습니다. 기준 처리 시점=$expected. " +
                        "지우거나 옮겼다면 기준에서도 줄을 뺍니다"

                expected != now ->
                    problems += "리스너 $listener (이벤트 $event): 기준 처리 시점=$expected, 실제 처리 시점=$now"
            }
        }
        return problems
    }

    /** `tx=UNDECLARED(사유)` 는 사유를 떼고 맞댄다. 사유는 사람이 쓰는 판단이라 소스에서 못 읽는다. */
    fun diffSites(baseline: List<String>, actual: List<String>): List<String> {
        val expected = baseline.map { it.replace(Regex("UNDECLARED\\(.*\\)"), "UNDECLARED") }.sorted()
        val now = actual.sorted()
        val problems = mutableListOf<String>()
        val remaining = now.toMutableList()
        expected.forEach { if (!remaining.remove(it)) problems += "기준에만 있음(소스에 없거나 트랜잭션 선언이 바뀜): $it" }
        remaining.forEach { problems += "소스에만 있음(기준에 없음): $it" }
        return problems
    }

    /** 이벤트별 effective 리스너(상위 타입을 받는 리스너 포함)를 단계 순으로 적은 문자열과 순서 근거. */
    fun orderOf(scan: EventTimingScanner.Scan, event: String): Pair<String, String>? {
        val heard = scan.listenersOf(event)
        if (heard.size < 2) return null
        val groups = heard.groupBy { it.stage }.toSortedMap().values.map { group ->
            group.sortedWith(compareBy({ it.order ?: Int.MAX_VALUE }, { it.owner }))
        }
        val sequence = groups.joinToString(" > ") { group ->
            group.joinToString(", ") { "${it.owner}[${it.timing}]" + (it.order?.let { n -> "@Order($n)" } ?: "") }
        }
        val basis = when {
            groups.all { it.size == 1 } -> "단계로 고정"
            groups.filter { it.size > 1 }.all { g -> g.all { it.order != null } } -> "@Order 로 고정"
            else -> "빈 등록 순서에 기댐"
        }
        return sequence to basis
    }

    fun diffOrders(baseline: Map<String, List<String>>, scan: EventTimingScanner.Scan): List<String> {
        val problems = mutableListOf<String>()
        val actual = scan.events().mapNotNull { event -> orderOf(scan, event)?.let { event to it } }.toMap()
        (baseline.keys + actual.keys).sorted().forEach { event ->
            val expected = baseline[event]
            val now = actual[event]
            when {
                now == null -> problems += "순서 $event: 기준에는 있으나 리스너가 둘 미만입니다. 기준=${expected?.take(2)}"

                expected == null ->
                    problems += "순서 $event: 리스너가 둘 이상인데 기준에 없습니다. 실제=${now.first} (${now.second}). " +
                        "실행 순서가 결과에 영향을 주는지 한 줄로 판단해 `order` 줄에 적습니다"

                expected.size < 3 || expected[2].isBlank() ->
                    problems += "순서 $event: 영향 판단이 비었습니다. `order | 이벤트 | 순서 | 근거 | 영향 판단` 형식입니다"

                expected[0] != now.first || expected[1] != now.second ->
                    problems += "순서 $event: 기준 순서=${expected[0]} (${expected[1]}), 실제 순서=${now.first} (${now.second})"
            }
        }
        return problems
    }

    fun diffRetries(
        baseline: Map<String, List<String>>,
        scan: EventTimingScanner.Scan,
        files: List<java.io.File>,
    ): List<String> {
        val problems = mutableListOf<String>()
        val texts = files.associate { it.nameWithoutExtension to it.readText() }
        val wanted = scan.listeners.filter { !it.timing.startsWith("SYNC") }.associateBy { it.key }
        (wanted.keys - baseline.keys).sorted().forEach {
            problems += "재시도 $it: 커밋 뒤·비동기 리스너인데 `retry` 줄이 없습니다. 실패했을 때 다시 처리하는 경로를 적습니다"
        }
        (baseline.keys - wanted.keys).sorted().forEach { problems += "재시도 $it: 기준에는 있으나 해당 리스너가 없습니다" }
        baseline.filterKeys { it in wanted }.forEach { (key, fields) ->
            val (kind, target) = fields.firstOrNull()?.split(":", limit = 2)?.let { it[0] to it.getOrElse(1) { "" } }
                ?: return@forEach
            val ok = when (kind) {
                "SCHEDULED" -> target.split("#").let { (clazz, fn) ->
                    texts[clazz]?.let { Regex("@Scheduled\\([^)]*\\)\\s*fun\\s+$fn\\s*\\(").containsMatchIn(it) } ==
                        true
                }

                "SELF" -> texts[key.substringBefore(" | ")]?.contains(Regex("fun\\s+$target\\s*\\(")) == true

                "MANUAL" -> texts[target]?.contains(Regex("class\\s+$target\\b")) == true

                "NONE" -> target.isNotBlank()

                else -> false
            }
            if (!ok) problems += "재시도 $key: `${fields.first()}` 경로를 소스에서 못 찾았거나 형식이 틀립니다"
        }
        return problems
    }
}
