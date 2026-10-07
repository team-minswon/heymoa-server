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

    @Test
    fun `소스 루트가 하나면 그 소스 전부를 돌려준다`() {
        write("src/main/kotlin/a/A.kt")
        write("src/main/kotlin/a/b/B.kt")
        write("src/main/resources/ignored.kt")

        val names = RepoLayout(repo).kotlinSources().map { it.name }

        assertThat(names).containsExactlyInAnyOrder("A.kt", "B.kt")
    }

    @Test
    fun `모듈마다 소스 루트가 있으면 루트와 모듈 소스를 전부 돌려준다`() {
        write("src/main/kotlin/Root.kt")
        write("core/src/main/kotlin/Core.kt")
        write("modules/realtime/src/main/kotlin/Realtime.kt")
        write("build/src/main/kotlin/Generated.kt")
        write(".worktrees/x/src/main/kotlin/Other.kt")

        val layout = RepoLayout(repo)

        assertThat(layout.sourceRoots()).hasSize(3)
        assertThat(
            layout.kotlinSources().map {
                it.name
            },
        ).containsExactlyInAnyOrder("Root.kt", "Core.kt", "Realtime.kt")
    }

    @Test
    fun `소스 집합을 가려 test 소스만 돌려준다`() {
        write("src/main/kotlin/M.kt")
        write("api/src/test/kotlin/T.kt")

        assertThat(RepoLayout(repo).kotlinSources("test").map { it.name }).containsExactly("T.kt")
    }

    @Test
    fun `소스가 없으면 실패한다`() {
        write("src/main/resources/application.yml")
        Files.createDirectories(repo.resolve("src/main/kotlin"))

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

    @Test
    fun `돌려준 main 소스 수가 git 이 추적하는 소스 수와 같다`() {
        val root = RepoLayout.current.root
        val tracked = ProcessBuilder(
            "git",
            "ls-files",
            "--cached",
            "--others",
            "--exclude-standard",
            "--",
            ":(glob)**/src/main/kotlin/**/*.kt",
        ).directory(root.toFile()).redirectErrorStream(true).start()
            .let { p ->
                p.inputStream.bufferedReader().readLines().also { check(p.waitFor() == 0) { it.joinToString() } }
            }

        assertThat(tracked).isNotEmpty()
        assertThat(RepoLayout.current.kotlinSources()).hasSize(tracked.size)
    }
}
