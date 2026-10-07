package com.heymoa.support

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class RepoLayoutTest {
    @TempDir
    lateinit var repo: Path

    private fun write(relative: String) {
        val file = repo.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, "class X")
    }

    private fun settings(vararg modules: String) {
        Files.writeString(
            repo.resolve("settings.gradle.kts"),
            "// include(\"commented\")\ninclude(${modules.joinToString {
                "\"$it\""
            }})\nincludeBuild(\"build-logic\")\n",
        )
    }

    @Test
    fun `모듈 목록은 설정의 include 선언에서 얻고 주석과 includeBuild 는 뺀다`() {
        settings("core", "api")

        assertThat(RepoLayout(repo).modules).containsExactly("root", "core", "api")
    }

    @Test
    fun `소스 루트가 조립 모듈 하나면 그 소스 전부를 돌려준다`() {
        settings("core")
        write("src/main/kotlin/a/A.kt")
        write("src/main/kotlin/a/b/B.kt")
        write("src/main/resources/ignored.kt")

        val sources = RepoLayout(repo).moduleSources()

        assertThat(sources.map { it.file.name }).containsExactlyInAnyOrder("A.kt", "B.kt")
        assertThat(sources.map { it.module }.toSet()).containsExactly("root")
    }

    @Test
    fun `선언한 모듈마다 소스를 모으고 선언하지 않은 폴더는 읽지 않는다 - 빈 모듈 폴더는 건너뛴다`() {
        settings("core", "persistence", "realtime")
        write("src/main/kotlin/Root.kt")
        write("core/src/main/kotlin/Core.kt")
        write("realtime/src/main/kotlin/Realtime.kt")
        Files.createDirectories(repo.resolve("persistence"))
        write("build-logic/src/main/kotlin/Logic.kt")
        write("build/src/main/kotlin/Generated.kt")
        write(".worktrees/x/src/main/kotlin/Other.kt")

        val sources = RepoLayout(repo).moduleSources()

        assertThat(sources.map { it.module to it.file.name }).containsExactlyInAnyOrder(
            "root" to "Root.kt",
            "core" to "Core.kt",
            "realtime" to "Realtime.kt",
        )
    }

    @Test
    fun `소스 집합을 가려 test 소스만 돌려준다`() {
        settings("api")
        write("src/main/kotlin/M.kt")
        write("api/src/test/kotlin/T.kt")

        assertThat(RepoLayout(repo).kotlinSources("test").map { it.name }).containsExactly("T.kt")
    }

    @Test
    fun `소스가 없으면 실패한다`() {
        settings("core")
        write("src/main/resources/application.yml")
        Files.createDirectories(repo.resolve("src/main/kotlin"))
        Files.createDirectories(repo.resolve("core/src/main/kotlin"))

        assertThatThrownBy { RepoLayout(repo).kotlinSources() }.isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `없는 파일을 읽으면 실패한다`() {
        assertThatThrownBy { RepoLayout(repo).file("asyncapi.yml") }.isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `저장소 루트는 하위 디렉터리에서 위로 올라가 찾는다`() {
        Files.createFile(repo.resolve("settings.gradle.kts"))
        val deep = Files.createDirectories(repo.resolve("a/b/c"))

        assertThat(RepoLayout.findRoot(deep)).isEqualTo(repo)
    }

    /** 선언된 모든 모듈의 `src/main/kotlin` 아래 git 추적(미추적 포함, 무시 제외) `.kt` 파일. */
    private fun trackedMainSources(root: Path): List<String> = RepoLayout.declaredModules(root).flatMap { module ->
        val dir = if (module == RepoLayout.ROOT_MODULE) "src/main/kotlin" else "$module/src/main/kotlin"
        val p = ProcessBuilder("git", "ls-files", "--cached", "--others", "--exclude-standard", "--", dir)
            .directory(root.toFile()).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readLines().also { check(p.waitFor() == 0) { it.joinToString() } }
    }.filter { it.endsWith(".kt") }

    private fun assertSourceCount(layout: RepoLayout) {
        assertThat(layout.kotlinSources()).hasSize(trackedMainSources(layout.root).size)
    }

    @Test
    fun `돌려준 main 소스 수가 모듈별 src main kotlin 의 git 추적 파일 수의 합과 같다`() {
        assertThat(trackedMainSources(RepoLayout.current.root)).isNotEmpty()
        assertSourceCount(RepoLayout.current)
    }

    @Test
    fun `모듈 목록에서 소스를 가진 모듈을 하나 빼면 소스 수 단언이 실패한다`() {
        check(ProcessBuilder("git", "init", "-q").directory(repo.toFile()).start().waitFor() == 0)
        settings("core", "api")
        write("src/main/kotlin/Root.kt")
        write("core/src/main/kotlin/Core.kt")
        write("api/src/main/kotlin/Api.kt")

        assertSourceCount(RepoLayout(repo))
        assertThatThrownBy {
            assertSourceCount(RepoLayout(repo).without("api"))
        }.isInstanceOf(AssertionError::class.java)
    }
}
