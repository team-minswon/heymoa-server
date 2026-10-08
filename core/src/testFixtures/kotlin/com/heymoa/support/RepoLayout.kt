package com.heymoa.support

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory

/**
 * 소스·설정·계약·배포 정의 파일을 **작업 디렉터리와 무관하게** 찾는 자리다. 테스트가 `File("src/main/kotlin")`
 * 처럼 상대 경로를 쓰면 모듈 작업 디렉터리에서 돌 때 깨지거나 빈 입력으로 조용히 통과한다.
 *
 * 기준은 모듈이 아니라 **저장소 루트**(`settings.gradle.kts` 가 있는 디렉터리)다. 소스를 가진 곳은 조립 모듈(루트)과
 * `settings.gradle.kts` 의 `include(...)` 가 선언한 모듈 폴더([modules])이고, 폴더를 뒤져 찾지 않는다 — 폴더를 뒤지면
 * 선언하지 않은 폴더(`build-logic` 등)와 모듈 선언의 누락을 구분하지 못한다. 선언만 있고 소스가 아직 없는 모듈은
 * 건너뛰고, 소스가 하나도 없으면 실패한다. 소스를 읽는 규칙 테스트는 전부 이 helper 를 거친다(모듈 목록이 한 곳이다).
 */
class RepoLayout(val root: Path, val modules: List<String> = declaredModules(root)) {
    /** 저장소 루트 기준 상대 경로의 파일. 모듈 밖(계약·배포 정의)도 같은 방식으로 읽는다. */
    fun file(relative: String): File = root.resolve(relative).toFile().also {
        check(it.exists()) { "$relative 를 저장소 루트(${root.toAbsolutePath()})에서 못 찾았습니다." }
    }

    /** 이 모듈 목록에서 [module] 만 뺀 배치. 모듈이 빠져 입력이 줄어드는 사고를 시험하는 데 쓴다. */
    fun without(module: String) = RepoLayout(root, modules - module)

    /** `src/<sourceSet>/<language>` 디렉터리. 소스 폴더가 아직 없는 모듈은 건너뛴다. */
    fun sourceRoots(sourceSet: String = "main", language: String = "kotlin"): List<Path> =
        modules.map { moduleDir(it).resolve("src/$sourceSet/$language") }.filter { it.isDirectory() }

    /** [sourceRoots] 아래 모든 `.kt` 파일과 그 소속 모듈. 비면 실패한다 — 빈 입력으로 통과하지 않게. */
    fun moduleSources(sourceSet: String = "main"): List<ModuleSource> {
        val found = modules.flatMap { module ->
            val dir = moduleDir(module).resolve("src/$sourceSet/kotlin")
            if (!dir.isDirectory()) {
                emptyList()
            } else {
                dir.toFile().walk().filter {
                    it.isFile && it.extension == "kt"
                }.map { ModuleSource(module, it) }.toList()
            }
        }
        check(found.isNotEmpty()) { "src/$sourceSet/kotlin 소스를 모듈 $modules 아래(${root.toAbsolutePath()})에서 못 찾았습니다." }
        return found
    }

    fun kotlinSources(sourceSet: String = "main"): List<File> = moduleSources(sourceSet).map { it.file }

    private fun moduleDir(module: String): Path = if (module == ROOT_MODULE) root else root.resolve(module)

    companion object {
        /** 조립 모듈(루트 프로젝트)의 이름. 소스가 아직 이동하지 않은 동안 소스 대부분이 여기 있다. */
        const val ROOT_MODULE = "root"
        private val INCLUDE = Regex("include\\s*\\(([^)]*)\\)")
        private val QUOTED = Regex("\"([^\"]+)\"")

        /** `settings.gradle.kts` 의 `include("a", "b")` 선언(주석 제외)에서 얻은 모듈 폴더. 조립 모듈이 앞에 온다. */
        fun declaredModules(root: Path): List<String> {
            val settings = root.resolve("settings.gradle.kts")
            val code = if (settings.exists()) {
                Files.readAllLines(settings).filterNot {
                    it.trimStart().startsWith("//")
                }
            } else {
                emptyList()
            }
            val included = INCLUDE.findAll(code.joinToString("\n")).flatMap { m ->
                QUOTED.findAll(m.groupValues[1]).map { it.groupValues[1].removePrefix(":").replace(':', '/') }
            }
            return listOf(ROOT_MODULE) + included.toList()
        }

        /** 지금 테스트가 도는 저장소. 작업 디렉터리에서 위로 올라가며 `settings.gradle.kts` 를 찾는다. */
        val current: RepoLayout by lazy { RepoLayout(findRoot(Path.of("").toAbsolutePath())) }

        fun findRoot(start: Path): Path = generateSequence(start) { it.parent }
            .firstOrNull { it.resolve("settings.gradle.kts").exists() }
            ?: error("settings.gradle.kts 가 있는 저장소 루트를 $start 위로 못 찾았습니다.")
    }
}

/** 소스 파일과 그것을 가진 모듈([RepoLayout.ROOT_MODULE] 또는 모듈 폴더 이름). */
data class ModuleSource(val module: String, val file: File)
