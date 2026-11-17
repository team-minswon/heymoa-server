package com.heymoa.support

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory

class RepoLayout(val root: Path, val modules: List<String> = declaredModules(root)) {
    fun file(relative: String): File = root.resolve(relative).toFile().also {
        check(it.exists()) { "$relative 를 저장소 루트(${root.toAbsolutePath()})에서 못 찾았습니다." }
    }

    fun without(module: String) = RepoLayout(root, modules - module)

    fun sourceRoots(sourceSet: String = "main", language: String = "kotlin"): List<Path> =
        modules.map { moduleDir(it).resolve("src/$sourceSet/$language") }.filter { it.isDirectory() }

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
        const val ROOT_MODULE = "root"
        private val INCLUDE = Regex("include\\s*\\(([^)]*)\\)")
        private val QUOTED = Regex("\"([^\"]+)\"")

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

        val current: RepoLayout by lazy { RepoLayout(findRoot(Path.of("").toAbsolutePath())) }

        fun findRoot(start: Path): Path = generateSequence(start) { it.parent }
            .firstOrNull { it.resolve("settings.gradle.kts").exists() }
            ?: error("settings.gradle.kts 가 있는 저장소 루트를 $start 위로 못 찾았습니다.")
    }
}

data class ModuleSource(val module: String, val file: File)
