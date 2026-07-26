# 테스트 스택과 명명

## 무엇으로 쓰나

| 종류 | 도구 | 기반 클래스 |
|---|---|---|
| 단위 | Kotest `DescribeSpec` + MockK | — |
| 통합 | JUnit 5 | `AbstractIntegrationTest` |
| E2E | JUnit 5 | `AbstractE2eTest` |

- 통합 테스트는 대상 클래스명 + **`IT`** (`OAuth2LoginService` → `OAuth2LoginServiceIT`).
- E2E는 대상 클래스명 + **`E2eTest`** (`WorkspaceController` → `WorkspaceControllerE2eTest`).
- **`*IntegrationTest` 접미어나 대상 클래스명을 뺀 축약형을 쓰지 않습니다.**
- JUnit 통합 테스트의 값·예외 검증은 AssertJ `assertThat` / `assertThatThrownBy`입니다.
- **`@DisplayName`을 쓰지 않습니다.** Kotlin backtick 한글 메서드명으로 의도를 씁니다. 모든 테스트 이름(Kotest 스펙 명칭 포함)은 한글입니다.

## 무엇을 테스트하나

Getter/Setter나 보일러플레이트에 대한 의미 없는 테스트는 쓰지 않습니다 (YAGNI).
아래 셋에 집중합니다.

| 영역 | 무엇을 |
|---|---|
| 동시성 | 비관적 락 획득, 데이터 누수 방지 |
| 분기 흐름 | 멱등성·레이트 리밋의 엣지 케이스 |
| 핵심 흐름 | API 진입부터 백그라운드 Worker 접수까지의 E2E |

## 커밋 전

```bash
./gradlew spotlessCheck build
```

ktlint가 `build`를 게이트합니다. CI(`.github/workflows/ci.yml`)가 PR과 `main`·`dev` push에서
같은 둘을 돌리므로, 로컬에서 통과시키지 않으면 PR에서 그대로 빨간불이 됩니다.
