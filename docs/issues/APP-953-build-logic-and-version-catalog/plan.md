# 빌드 공통 설정 — build-logic 규약 플러그인 · 버전 카탈로그 — 구현 기록

- 이슈: APP-953 (PRO-57-I03)
- 정본: docs `projects/PRO-57-하나의-boot-안에서-ws와-api-경계-분리/docs/issues/PRO-57-I03-build-logic-and-version-catalog.md`, 구조는 같은 폴더 위 `docs/architecture.md` 「빌드 관리」
- 기준 커밋(이동 전): `e0ee79ef` (프로젝트 브랜치 팁). 소스(`src/`)는 건드리지 않았다. 이동 전 측정은 이 커밋의 별도 `git worktree add --detach` 에서, 이동 후는 이 브랜치에서 같은 스크립트로 쟀다

## 구조

```
settings.gradle.kts            pluginManagement { includeBuild("build-logic") }
gradle/libs.versions.toml      버전 카탈로그 (루트와 build-logic 이 같은 파일을 읽는다)
build-logic/                   복합 빌드. 규약 플러그인 4개
  settings.gradle.kts          같은 카탈로그를 libs 로 가져온다
  build.gradle.kts             kotlin-dsl. 플러그인 마커를 카탈로그 [plugins] 에서 만들어 classpath 에 올린다
  src/main/kotlin/
    heymoa.kotlin-conventions        모든 Kotlin 모듈
    heymoa.persistence-conventions   엔티티를 가진 모듈
    heymoa.contract-conventions      계약 생성
    heymoa.boot-jar-conventions      실행 jar (조립 모듈만)
build.gradle.kts               plugins { id("heymoa.…") 넷 } + group/version + dependencies
```

| 규약 플러그인 | 담는 것 | 이 이슈에서 적용되는 곳 |
|---|---|---|
| `heymoa.kotlin-conventions` | Kotlin jvm · `kotlin-spring` · Boot BOM(`dependency-management` + `spring-boot-dependencies`) · toolchain 25 · `repositories` · 컴파일러 옵션 · spotless · 테스트 환경(JUnit·힙·로캘·`asyncapi.yml` 입력) · kover 필터 | 루트 |
| `heymoa.persistence-conventions` | `kotlin-jpa` · allopen(`@Entity`·`@MappedSuperclass`·`@Embeddable`) · KSP · `querydsl-jpa` · Querydsl KSP 코드 생성기. 모듈 이름을 가정하지 않는다 | 루트 (엔티티가 여기 있다) |
| `heymoa.contract-conventions` | `openapi3 {}` · `normalizeOpenApi3` · `finalizedBy` | 루트 |
| `heymoa.boot-jar-conventions` | Boot 플러그인(`bootJar`). 출력은 Boot 기본값 그대로 | 루트 |

`persistence`·`contract`·`boot-jar` 는 `kotlin-conventions` 를 `plugins {}` 에서 같이 건다. 그래서 어느 규약을 붙여도 `kotlin-spring` 과 Boot BOM 이 따라오고, 새 모듈이 공통 설정을 빠뜨릴 수 없다.

**BOM 을 모든 모듈에 거는 방법(이슈 「위험과 열린 질문」의 답).** `kotlin-conventions` 가 `io.spring.dependency-management` 를 적용하고 카탈로그의 `spring-boot-bom` 을 `mavenBom` 으로 가져온다. Boot 플러그인은 `boot-jar-conventions` 에만 있지만 BOM 은 Boot 플러그인과 무관하게 걸린다. 시험: 임시 하위 모듈에 `heymoa.kotlin-conventions` 만 붙이고 `spring-boot-starter-webmvc`·`testcontainers-postgresql` 을 버전 없이 선언했더니 `-> 4.1.1`·`-> 2.0.5` 로 해석됐다(임시 프로젝트, 커밋 안 함).

## 버전 카탈로그

`[versions]`·`[libraries]`·`[plugins]` 에는 플러그인, Boot 가 관리하지 않는 라이브러리, 명시적 BOM(`aws-sdk-bom`·`spring-cloud-aws-bom`·`spring-boot-bom`)만 있다. 루트에서 사라진 `val …Version` 아홉 개 중 **`testcontainersVersion`(2.0.5) 만 카탈로그에 옮기지 않았다** — Boot 4.1.1 BOM 이 `testcontainers.version=2.0.5` 로 같은 값을 관리하므로 버전 없는 선언으로 바꿨다(해석 결과가 같다 — 아래). 다른 값은 BOM 에 없는 것임을 `spring-boot-dependencies-4.1.1.pom` 에서 확인했다(`rest-assured`·`okhttp mockwebserver`·`querydsl`(io.github.openfeign)·`aws sdk`·`resilience4j`·`mcp`·`kotest`·`mockk` 등).

Boot 관리 라이브러리의 개별 버전이 카탈로그에 없다: `testcontainers` 는 카탈로그 머리말 주석에만 나오고 버전 줄은 없다. `springBoot`(BOM 자체의 버전)·`kotlin`(플러그인)은 있되 BOM 이 관리하는 라이브러리 항목이 아니다.

## 증거

### 1. 의존성 해석 결과

`./gradlew dependencies --configuration runtimeClasspath` / `testRuntimeClasspath` 출력에서 그룹:이름:해석된 버전만 뽑아 정렬·중복 제거해 맞댔다.

| 구성 | 이전 | 이후 | 결과 |
|---|---|---|---|
| `runtimeClasspath` | 237 | 237 | 동일(`cmp`) |
| `testRuntimeClasspath` | 354 | 354 | 동일(`cmp`) |

트리 출력의 원문 차이는 둘이다. 같은 노드가 어느 가지에서 먼저 펼쳐지느냐(`(*)`)가 선언 순서 때문에 바뀌어 `querydsl-jpa` 줄이 위로 올라갔고(영속 규약이 먼저 더한다), `testcontainers-postgresql:2.0.5` 가 `testcontainers-postgresql -> 2.0.5` 로 적힌다(버전 없는 선언). 해석된 좌표는 같다.

### 2. 산출물

| 항목 | 이전 | 이후 |
|---|---|---|
| `clean bootJar` → `build/libs` | `heymoa-server-0.0.1-SNAPSHOT.jar` 하나 | 같음 |
| `unzip -Z1` 이름 목록(정렬) | 2861 줄 | 동일(`cmp`) |
| `clean openapi3` → `openapi3.yml` sha256 | `2f7b0792…a7f276` | 동일 |
| `asyncapi.yml` sha256 | `56b8892c…b0a53` | 동일 |

이전 값이 APP-944 기준선(`baseline/contract.sha256`)과 같고, 이후 값은 그 스크립트로도 맞댔다: `contract.sh build ../../.. <출력>` → `contract.sh compare baseline/contract.sha256 <출력>` 이 `계약 산출물: 차이 없음`, 종료 코드 0.

### 3. 설정 값 대조표

Gradle 에서 설정이 끝난 뒤 `init script` 로 같은 코드로 읽어 낸 값이다(이전은 `e0ee79ef`, 이후는 이 브랜치).

| 항목 | 이전(루트 `build.gradle.kts`) | 이후(`build-logic`) | 같은가 |
|---|---|---|---|
| `compileKotlin`·`compileTestKotlin` `freeCompilerArgs` | `-Xannotation-default-target=param-property` `-Xemit-jvm-type-annotations` `-Xjsr305=strict` | 같음 | 같다 |
| `jvmTarget` · 컴파일 JDK | `JVM_25` · 25 | 같음 | 같다 |
| `java.toolchain.languageVersion` | 25 | 25 | 같다 |
| allopen 어노테이션 | `Embeddable` `Entity` `MappedSuperclass` (`jakarta.persistence.*`) | 같음 | 같다 |
| `test` 프레임워크 | JUnit Platform | 같음 | 같다 |
| `test.maxHeapSize` | `2g` | `2g` | 같다 |
| `test` 환경 `LANG` · `LC_ALL` | `en_US.UTF-8` · `en_US.UTF-8` | 같음 | 같다 |
| `test` 입력 `asyncApiContract` | `rootProject.file("asyncapi.yml")` | 같음(코드를 그대로 옮겼다) | 같다 |
| kover 제외 `classes` | `com.heymoa.Application` `com.heymoa.ApplicationKt` | 같음 | 같다 |
| kover 제외 `annotatedBy` | `com.querydsl.core.annotations.Generated` | 같음 | 같다 |
| `spotlessKotlin` 대상 | `src/**/*.kt` 1716 파일 | `src/**/*.kt` 같은 1716 파일 (+ `build-logic/src/**/*.kt` 는 지금 0 파일) | 같다 |
| `spotlessKotlinGradle` 대상 | `build.gradle.kts` `settings.gradle.kts` (2) | 그 둘 + `build-logic` 안의 `*.gradle.kts` 6 = 8 | **의도한 추가** |
| `bootJar` 출력 | `build/libs/heymoa-server-0.0.1-SNAPSHOT.jar` | 같음 | 같다 |
| `openapi3` 출력·스니펫 | `build/api-spec` · `build/generated-snippets` | 같음 | 같다 |

유일하게 다른 값은 포맷 대상이다. **`spotless` 는 `build-logic` 도 검사하기로 했다.** 규약 플러그인이 포맷 규칙의 원본인데 자기가 규칙을 안 지키면 안 되고, `build-logic` 안의 `*.gradle.kts` 가 이 레포에서 처음으로 `src/` 밖에 생긴 Kotlin 코드다. 루트 프로젝트에서만 그 경로를 더하고(`kotlin-conventions` 안의 `isRoot`), 다른 모듈의 대상은 `src/**/*.kt` · `*.gradle.kts` 그대로다. 규칙 문서(`testing`)에 이 사실을 적었다.

루트 `build.gradle.kts` 에 남은 것은 `plugins {}`(규약 넷), `group`·`version`·`description`, `dependencies {}` 뿐이다. 컴파일러 옵션(`kotlin {}`)·테스트 환경(`tasks … Test`)·포맷(`spotless {}`)·커버리지(`kover {}`)·계약 생성(`openapi3 {}`·`normalizeOpenApi3`)·`allOpen {}`·`java {}`·`repositories {}` 는 하나도 없다.

### 4. Docker 빌드

`docker build -f deploy/app/Dockerfile .`(타깃 없음) 성공, 마지막 단계 `runtime` 이미지의 `/app/app.jar` 확인. Docker Desktop(메모리 7.7GiB)에서 돌렸다. 이 이슈의 Dockerfile 변경은 둘이다.

1. `COPY build-logic ./build-logic` — 이슈가 정한 변경. `.dockerignore` 에 `build-logic/build` · `build-logic/.gradle` · `build-logic/.kotlin` 을 더해 로컬 산출물이 컨텍스트에 안 섞이게 했다
2. `COPY settings.gradle.kts build.gradle.kts gradle.properties ./` — **이슈가 정하지 않은 변경이다.** 아래 이유로 필요했다

**왜 `gradle.properties` 도 복사하나.** 1 만 하고 빌드했더니 `compileKotlin` 이 `OutOfMemoryError: GC overhead limit exceeded` 로 죽었다(두 번 재현). builder 단계는 원래 `gradle.properties` 를 복사하지 않아 Kotlin 데몬이 기본 힙(`-Xmx512m`)으로 뜬다 — 이동 전 `e0ee79ef` 는 같은 환경에서 성공했지만(41s) 그 여유가 얼마나 있었는지는 모른다. `build-logic` 이 Kotlin 컴파일을 한 번 더 하면서(별도 데몬이 하나 더 뜬다) 그 여유가 사라졌다. `-Xmx512m` 로 뜬 데몬 인수를 `--info` 로 확인했고, `gradle.properties` 를 복사하면 같은 Docker 환경에서 통과한다(1분 5초). 규칙을 지키려면 이 한 줄이 필요하다고 판단했다. 이슈가 「유일한 Dockerfile 변경」이라 적었으므로 PR 에서 판단을 받는다. 되돌리려면 이 줄과 위 주석을 빼면 되지만 그러면 Docker 빌드가 실패한다.

`build-logic` 복사를 뺐을 때 설정 단계에서 죽는지는 시험하지 않았다(이슈가 적은 것을 그대로 따랐다).

### 5. 기준선 대조 (APP-944 스크립트)

| 대조 | 명령 | 결과 |
|---|---|---|
| 계약 해시 | `contract.sh build ../../.. …` → `compare baseline/contract.sha256 …` | 차이 없음, 0 |
| 테스트 목록·결과 | `./gradlew spotlessCheck build` 후 `test-results.sh compare` | 차이 없음 (2914건), 0. 전체 2924건 실패 0 · 건너뜀 0 |
| 리스너 처리 시점 | `listeners.sh compare` | 차이 없음, 0 |
| 컨텍스트 인벤토리 | 전체 `build` 가 쓴 `build/baseline/inventory.txt` 를 `cmp` | 바이트 동일 |

## 고친 문서

- `AGENTS.md`: 「Spring Boot 3.5」 → 「Spring Boot 4.1」(`build.gradle.kts` 의 `org.springframework.boot` 4.1.1 과 맞춘다). 「어디에 무엇이 있나」 표에 `build-logic/` 와 `gradle/libs.versions.toml` 행을 더했다
- `harness/rules/testing.md`: 「spotless target은 `src/**/*.kt`와 `*.gradle.kts`뿐」 → `build-logic/` 포함
- `gradle.properties`: 주석이 `build.gradle.kts` 가 힙을 박는다고 적던 것을 규약 플러그인으로 고쳤다

그 밖의 규칙 문서(`harness/rules`, `pr-flow`)에는 루트 `build.gradle.kts` 의 설정 위치를 가리키는 문장이 없었다(`grep` 확인).

## 안 한 것

- 소스 이동·모듈 분할(후속 이슈). `group`/`version` 은 프로젝트 정체성이라 루트에 뒀다 — 모듈이 생기면 그때 정한다
- `heymoa.contract-conventions` 의 「집계」 task 와 `restdocs-api-spec-mockmvc` 의 의존 선언 이동(`I36`, 지금은 루트 `dependencies` 에 남아 있다)
- LINE `build-recipe-plugin`, 새 의존성
- `kotlin-conventions` 가 `asyncapi.yml` 을 테스트 입력으로 거는 것을 계약 규약으로 옮기는 일(지금은 모든 모듈의 테스트가 같은 입력을 건다 — 좁게 잡으면 빠뜨릴 수 있어 넓게 뒀다)

## 위험

- build-logic 안의 Kotlin 은 Gradle 이 내장한 컴파일러(2.3.20)로 컴파일되고 앱은 2.3.21 이다. 규약 플러그인은 Gradle API 만 써서 상관없지만 둘이 어긋난 버전이라는 것은 알아 둔다
- `build-logic` 이 바뀌면 루트의 모든 태스크가 다시 설정된다(복합 빌드의 성질). 증분 빌드 효과는 유지된다
- Docker 의 `gradle.properties` 복사는 위 4번 판단이다
