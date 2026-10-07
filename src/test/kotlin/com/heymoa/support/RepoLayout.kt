package com.heymoa.support

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.streams.asSequence

/**
 * 소스·설정·계약·배포 정의 파일을 **작업 디렉터리와 무관하게** 찾는 자리다. 테스트가 `File("src/main/kotlin")`
 * 처럼 상대 경로를 쓰면 모듈 작업 디렉터리에서 돌 때 깨지거나 빈 입력으로 조용히 통과한다.
 *
 * 기준은 모듈이 아니라 **저장소 루트**(`settings.gradle.kts` 가 있는 디렉터리)다. 소스 루트는
 * 루트 하나인 구조와 모듈마다 있는 구조를 모두 찾으므로(`src/main/kotlin`, `<모듈>/src/main/kotlin`)
 * 모듈을 옮겨도 이 helper 를 쓰는 테스트는 안 고친다. 소스가 하나도 없으면 실패한다.
 */
class RepoLayout(val root: Path) {
    /** 저장소 루트 기준 상대 경로의 파일. 모듈 밖(계약·배포 정의)도 같은 방식으로 읽는다. */
    fun file(relative: String): File = root.resolve(relative).toFile().also {
        check(it.exists()) { "$relative 를 저장소 루트(${root.toAbsolutePath()})에서 못 찾았습니다." }
    }

    /** `src/<sourceSet>/<language>` 디렉터리 전부. 루트 하나일 때도 모듈마다일 때도 같다. */
    fun sourceRoots(sourceSet: String = "main", language: String = "kotlin"): List<Path> {
        val suffix = listOf("src", sourceSet, language)
        val found = mutableListOf<Path>()

        fun walk(dir: Path, depth: Int) {
            if (depth > MAX_MODULE_DEPTH) return
            val candidate = suffix.fold(dir) { acc, part -> acc.resolve(part) }
            if (candidate.isDirectory()) found.add(candidate)
            Files.list(dir).use { children ->
                children.asSequence()
                    .filter { it.isDirectory() && !it.name.startsWith(".") && it.name !in SKIPPED && it.name != "src" }
                    .toList()
            }.forEach { walk(it, depth + 1) }
        }
        walk(root, 0)
        return found
    }

    /** [sourceRoots] 아래 모든 `.kt` 파일. 비면 실패한다 — 빈 입력으로 통과하지 않게. */
    fun kotlinSources(sourceSet: String = "main"): List<File> {
        val roots = sourceRoots(sourceSet)
        val files = roots.flatMap { r -> r.toFile().walk().filter { it.isFile && it.extension == "kt" }.toList() }
        check(files.isNotEmpty()) { "src/$sourceSet/kotlin 소스를 ${root.toAbsolutePath()} 아래에서 못 찾았습니다." }
        return files
    }

    companion object {
        private const val MAX_MODULE_DEPTH = 4
        private val SKIPPED = setOf("build", "node_modules", "out")

        /** 지금 테스트가 도는 저장소. 작업 디렉터리에서 위로 올라가며 `settings.gradle.kts` 를 찾는다. */
        val current: RepoLayout by lazy { RepoLayout(findRoot(Path.of("").toAbsolutePath())) }

        fun findRoot(start: Path): Path = generateSequence(start) { it.parent }
            .firstOrNull { it.resolve("settings.gradle.kts").exists() }
            ?: error("settings.gradle.kts 가 있는 저장소 루트를 $start 위로 못 찾았습니다.")
    }
}
