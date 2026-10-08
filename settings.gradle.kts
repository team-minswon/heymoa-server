pluginManagement {
    includeBuild("build-logic")
}

rootProject.name = "heymoa-server"

// 루트 프로젝트가 조립 모듈이다(APP-996). 소스 전체를 새 폴더로 옮기지 않고 jar·계약 산출물(`build/…`)을 계속 루트가 만든다.
// 모듈을 더할 때의 규칙:
//   1. 모듈은 루트 아래 하위 폴더로 두고 여기서 `include("<폴더>")` 로 선언한다 — 폴더 이름이 곧 프로젝트 이름이다
//   2. 루트 `build.gradle.kts` 의 `dependencies {}` 가 모든 모듈을 의존한다(`implementation(project(":<폴더>"))`)
//   3. Dockerfile 과 `.dockerignore` 는 고치지 않는다 — builder 가 컨텍스트째 복사하고 `**/build` 가 걸러낸다

// 모듈 선언(APP-1000). 소스는 아직 없다 — 이동은 후속 이슈다. 의존 방향은 각 모듈의 build.gradle.kts 가 정하고
// `harness/rules/architecture.md` 의 「모듈 의존 방향」이 표로 말한다.
include("core", "persistence", "infra", "api", "realtime")
