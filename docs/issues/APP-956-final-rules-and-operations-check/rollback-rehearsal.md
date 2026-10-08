# 롤백 리허설 기록 — APP-956 (qa.md Q9)

로컬 Docker 29.6.2 에서 했다. **lab·ECS·실제 AWS 에는 접근하지 않았고 운영에서는 아무것도 시험하지 않았다.** 스크립트는 같은 폴더의 `rehearse.sh`(`up` → `run` → `down`), 원문 출력은 `evidence/rehearse.log`(Flyway 의 반복 `Migrating schema` 줄 75개만 생략), `evidence/rehearse-extra.log`.

## 이미지

| 이름 | 소스 | 만든 법 |
|---|---|---|
| `heymoa-server:app956-before`(이전) | `origin/dev` = `c0c98a8a` | 아래 「이전 이미지를 `prebuilt` 로 만든 이유」 참조 |
| `heymoa-server:app956-after`(최종) | 이 브랜치(`646820de` + 문서) | `docker build -f deploy/app/Dockerfile .` — 기본 타깃(`runtime`), 소스에서 구움(77초, 레이어 캐시 일부) |

두 이미지 크기 407,014,916 / 407,311,704 바이트, 런타임 베이스(`eclipse-temurin:25-jre` + ffmpeg·curl·OTel agent)와 `ENTRYPOINT` 가 같다. 실행 jar:

| | 이전 | 최종 |
|---|---|---|
| `/app/app.jar` 크기 | 114,351,685 | 114,579,901 |
| `Main-Class` / `Start-Class` | `org.springframework.boot.loader.launch.JarLauncher` / `com.heymoa.ApplicationKt` | 같음 |
| `META-INF`·최상위 항목 diff(`BOOT-INF/classes`·`lib` 제외) | — | 0줄 |
| 프로젝트 모듈 jar | 없음(단일 모듈) | `BOOT-INF/lib/` 의 `core.jar`·`persistence.jar`·`infra.jar`·`api.jar`·`realtime.jar` |
| 마이그레이션 파일 | `BOOT-INF/classes/db/migration/` 81개 | `BOOT-INF/lib/persistence.jar` 의 `db/migration/` 81개. **이름 집합 동일(`cmp`)**, 옛 위치에는 0개 |

### 이전 이미지를 `prebuilt` 로 만든 이유 (발견)

`origin/dev` 의 `deploy/app/Dockerfile` 을 `--target` 없이(= 소스에서 굽는 `runtime`) 이 환경에서 빌드하면 builder 단계의 `./gradlew bootJar` 가 `compileKotlin` 에서 `OutOfMemoryError: GC overhead limit exceeded` 로 죽는다(`docker build` 두 번 재현, Docker VM 메모리 8GB). 원인은 `dev` 의 builder 가 `gradlew`·`gradle`·`settings.gradle.kts`·`build.gradle.kts`·`src` 만 복사하고 **`gradle.properties` 를 복사하지 않아** Kotlin 데몬이 기본 힙으로 뜨는 것이다(`gradle.properties` 의 `kotlin.daemon.jvmargs=-Xmx2g` 가 빠짐 — APP-996 의 Dockerfile 주석이 적은 바로 그 함정). 이 브랜치의 `COPY . .` 는 그 파일을 같이 들이므로 최종 이미지는 같은 환경에서 문제없이 구워졌다. 이 이슈는 `dev` 를 고치지 않으므로, 이전 이미지는 **`dev` 소스를 호스트에서 `./gradlew bootJar` 로 만들고 `dev` 의 Dockerfile 의 `prebuilt` 타깃(CI 가 쓰는 경로, 같은 `runtime-base` 위에 jar 만 COPY)으로** 구웠다. 런타임 레이어는 `runtime` 타깃과 같다.

## 환경

| 항목 | 값 |
|---|---|
| PostgreSQL | `postgres:18.4`(테스트의 `PostgresContainerInitializer` 와 같은 태그, 18.4 Debian), 데이터는 `--tmpfs` — 볼륨을 만들지 않음 |
| Valkey | `valkey/valkey:9.1`(`ValkeyContainerInitializer` 와 같은 태그, 9.1.2) |
| 네트워크 | 임시 사용자 정의 네트워크 `n956` |
| 앱 환경변수 | `SPRING_PROFILES_ACTIVE=local`(`application.yml` local 문서의 개발용 기본값 `heymoa/heymoa` 사용, 실제 비밀 아님), `SPRING_DATASOURCE_URL`·`REDIS_HOST` 만 컨테이너 이름으로 덮음, `AWS_SQS_LISTENER_ENABLED=false`, 더미 `AWS_ACCESS_KEY_ID`/`SECRET`/`REGION`, `OTEL_SDK_DISABLED=true` |
| 점검 | `/actuator/health`(호스트에서 + 컨테이너 안 `curl -fsS` — 태스크 정의 healthCheck 와 같은 명령), `ws-check.py`(APP-996 의 것: 쿠키 없는 STOMP 핸드셰이크 401, local 비밀값으로 만든 JWT 쿠키로 101 + STOMP `CONNECTED`), 기동 로그의 시작 줄·Flyway 줄·`ERROR` 수, `flyway_schema_history` |

## 결과 — 같은 DB 에 이전 → 최종 → 이전 → 최종

| 단계 | 이미지 | 헬스(호스트) | 컨테이너 안 `curl -fsS` | WebSocket | 시작 줄 | Flyway | `ERROR` | `flyway_schema_history` |
|---|---|---|---|---|---|---|---|---|
| 1 | 이전 | UP (~13s) | UP | 401 / 101 / CONNECTED, rc=0 | `Starting ApplicationKt … PID 1 (/app/app.jar …)`, `The following 1 profile is active: "local"`, `Tomcat started on port 8080`, `Started ApplicationKt in 9.36 seconds` | 빈 스키마 → `Successfully applied 81 migrations … now at version v20261006.1832` | 0 | 81 적용·실패 0, 목록 md5 `5af8f326…` |
| 2 | 최종 | UP (~15s) | UP | 401 / 101 / CONNECTED, rc=0 | 같은 형식, `Started ApplicationKt in 11.875 seconds` | `Current version … 20261006.1832`, `Schema "public" is up to date. No migration necessary.` | 0 | 81·실패 0, md5 **같음** |
| 3 | 이전 | UP (~14s) | UP | 같음, rc=0 | `Started … in 11.636 seconds` | up to date | 0 | 같음 |
| 4 | 최종 | UP (~12s) | UP | 같음, rc=0 | `Started … in 10.559 seconds` | up to date | 0 | 같음 |

추가 단독 시험(`evidence/rehearse-extra.log`): **빈 DB 에서 최종 이미지만 기동** — `Successfully applied 81 migrations … v20261006.1832`, 적용 81, 체크섬 목록 md5 가 이전 이미지가 만든 것과 같다(`5af8f326…`). 즉 두 이미지가 같은 파일 집합(위치만 다름)을 같은 체크섬으로 적용한다 — 단계 2·4 에서 Flyway 검증이 통과한 것도 같은 사실을 말한다.

기준선과 같은 점: 포트 8080(호스트 매핑 18956)·프로파일 `local` 하나·`Started ApplicationKt`·`ERROR` 0·헬스·WebSocket 응답 코드가 이전 이미지와 최종 이미지에서 같고, APP-996·APP-1001 의 리허설 기록과도 같다(그때도 401 / 101 / CONNECTED).

## 한 것과 못 한 것

| 한 것 | 못 한 것 |
|---|---|
| 이전↔최종 교차 기동 4단계, 같은 DB, 마이그레이션 적용·체크섬 동일, 빈 DB 에서 최종 단독 기동, 헬스·컨테이너 안 curl·STOMP 핸드셰이크 인증 | lab·ECS 에서의 기동과 실제 태스크 정의로 판정하는 healthCheck(같은 명령을 컨테이너 안에서 돌렸을 뿐) |
| 로그의 시작 줄·ERROR 수 | 운영의 로그 키·지표 이름·대시보드·알림(= I59, 병합 뒤 관측만) |
| jar 구조·마이그레이션 파일 집합 대조 | SQS·S3·SES·ai 호출 경로(`aws.sqs.listener.enabled=false`, 더미 자격 증명 — 기동에 필수가 아니어서 호출하지 않음), 오디오 프레임을 실은 전사 흐름(핸드셰이크·`CONNECTED` 까지만), ARM 이미지(호스트 아키텍처 그대로) |
| `prod` 프로파일 | `prod` 문서는 활성화하지 않았다(실제 값이 필요한 환경변수가 많다). `local` 프로파일로 시험했으므로 prod 문서만의 설정 오류는 이 리허설이 못 본다 |

## 정리

`rehearse.sh down` 과 임시 컨테이너 삭제 뒤 `docker ps -a`·`docker network ls` 에 이 작업의 컨테이너·네트워크가 없다. 이 작업이 만든 볼륨은 없다(PostgreSQL 은 `--tmpfs`, Valkey 컨테이너는 `--rm` 로 익명 볼륨이 같이 지워짐). 이미지 `heymoa-server:app956-before`·`app956-after` 는 남겨 두었다(필요하면 `docker rmi`). 정리 직후 `docker ps -a` 에 보이던 `postgres:18.4`·`valkey/valkey:9.1`·`testcontainers-ryuk` 컨테이너와 같은 시각에 생긴 볼륨은 이 작업이 만든 것이 아니다(다른 세션의 테스트 컨테이너 — 이름이 무작위, 기동 8초).
