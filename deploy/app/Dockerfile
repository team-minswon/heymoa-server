# syntax=docker/dockerfile:1

FROM eclipse-temurin:25-jdk AS builder

WORKDIR /workspace

# 소스는 폴더를 하나씩 고르지 않고 컨텍스트째 복사합니다(APP-996). 모듈이 루트 아래 하위 폴더로 늘어나므로
# (settings.gradle.kts 의 모듈 선언 규칙) 줄마다 폴더를 적으면 모듈 하나마다 이 줄을 또 고치게 됩니다.
# **무엇이 안 들어오는지는 `.dockerignore` 가 정합니다** — 모듈 폴더 안의 `build/` 가 섞이지 않게 `**/build` 로 걸러져 있습니다.
# 이 줄 하나가 규약 플러그인(`build-logic`, APP-953)과 `gradle.properties` 도 들입니다. 둘 다 빠지면 각각 설정 단계가
# 죽거나 Kotlin 데몬이 기본 힙(512m)으로 떠서 `compileKotlin` 이 OOM 으로 죽습니다(APP-953) — 개별로 적을 때 빠뜨리기 쉬웠던 것들입니다.
COPY . .

RUN chmod +x gradlew
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew bootJar --no-daemon

# 런타임 공통입니다. 여기서 아래 두 타깃이 갈리며, 다른 것은 jar 를 어디서 가져오느냐뿐입니다.
FROM eclipse-temurin:25-jre AS runtime-base

WORKDIR /app

# ffmpeg — 합본 FLAC 인코딩 (APP-419). **없으면 첫 배포에서 조립이 통째로 실패한다.**
# 나중에 붙이는 것이 아니라 조립과 같은 이슈다.
#
# 버전을 apt 가 주는 것으로 둔다. FLAC 인코더가 바뀌면 결과 크기가 달라지는데, 우리가
# 그 크기로 판정하는 것은 **입력 PCM 의 바이트 수**(크기 검산)이지 인코딩 결과가 아니라
# 여기 고정이 필요 없다. 베이스 이미지가 바뀌면 그때 같이 움직인다.
#
# curl — 태스크 정의의 healthCheck 가 `curl -fsS .../actuator/health` 다.
# 🔴 **`eclipse-temurin:21-jre` 에는 있었고 `25-jre` 에는 없다.** 베이스를 올릴 때 이것이
# 조용히 빠져서 새 태스크가 전부 `failed container health checks` 로 죽었다 (APP-659).
# 앱은 정상 기동했고 헬스체크 명령만 실패한 것이라 로그에 아무 단서도 없었다.
# wget 도 없으므로 대체재가 아니다.
# CI 가 주 단위 값을 넣어 레이어 캐시에 옛 패키지가 눌러앉지 않게 합니다(APP-745). 로컬은 비어 있습니다.
ARG APT_REFRESH=
RUN echo "apt refresh: ${APT_REFRESH}" \
    && apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg curl \
    && rm -rf /var/lib/apt/lists/*

# 합본 임시 파일이 사는 곳. **root overlay 를 쓰면 조립 하나가 API 까지 멈춘다.**
# compose 가 여기에 전용 볼륨을 물린다.
RUN mkdir -p /var/tmp/diarization

# OTel 자동 계측 agent(APP-254). 호스트에 두지 않고 이미지에 굽는다 — 이미지 하나로
# 재현되고 agent가 배포 단위에 묶인다. 호스트 파일이면 EC2 상태에 따라 동작이 갈린다.
#
# 버전과 체크섬을 고정한다. `latest`로 두면 소스가 그대로여도 재배포마다 다른 바이너리가
# 들어오고, 이미지 태그가 `heymoa-app:local` 고정이라 되돌릴 이미지도 없다. 게다가 이
# jar는 **JVM보다 먼저, 애플리케이션 전체에 접근 가능한 위치에서** 실행되므로 무엇이
# 들어왔는지 모르는 채로 두지 않는다.
#
# 올릴 때는 두 줄을 같이 바꾼다. 체크섬은 아래로 구한다.
#   curl -fsSL <위 URL> | shasum -a 256
ARG OTEL_AGENT_VERSION=v2.30.0
ARG OTEL_AGENT_SHA256=9d6bc2ad8dd8fb7f730984988e57b8ac0a82d81c7b3b8ae795378718733a509d

# GitHub의 일시적인 5xx는 재시도하되 고정된 체크섬이 맞아야 이미지를 만듭니다.
RUN mkdir -p /opt/otel \
    && curl -fsSL --retry 5 --retry-all-errors --retry-delay 3 \
        --connect-timeout 15 --max-time 120 \
        "https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/${OTEL_AGENT_VERSION}/opentelemetry-javaagent.jar" \
        -o /opt/otel/javaagent.jar \
    && echo "${OTEL_AGENT_SHA256}  /opt/otel/javaagent.jar" | sha256sum -c - \
    && chmod 644 /opt/otel/javaagent.jar

# 관측 소음 기본값 (APP-648). 태스크 정의의 환경변수가 이것을 덮으므로 운영에서 조정할
# 여지는 남는다. **여기 두는 이유는 지금 서버의 OTel 설정이 git 에 하나도 없기 때문이다** —
# 라이브 태스크 정의에만 있어서, 바꾸려면 추적되지 않는 수동 조작이 된다.
#
# 스케줄러 tick 하나가 스팬 4~5개로 번진다. 턴 워치독이 1초 주기라 도는 턴이 하나도 없어도
# `run` → 리포지토리 → SELECT → commit 이 매초 두 대에서 나간다 — 10분에 4,792개였다.
#
# ⚠ 처음에 「루트에서 끊으면 그 아래 JPA·SELECT 도 같이 안 생긴다」고 적었는데 **틀렸다.**
# 자바 에이전트는 **부모가 없어도 자식 계측이 각자 루트를 만든다.** 실측에서 `run` 은
# 1,198 → 0 이 됐지만 `findAllByStatus`·`SELECT …AgentChatTurn`·`SELECT postgres.agent_chat_turns`
# 는 1,197 로 그대로였다. server 전체는 −8% 에 그쳤다 (APP-652).
ENV OTEL_INSTRUMENTATION_SPRING_SCHEDULING_ENABLED=false
#
# 진짜 덩어리는 **이중 계측**이었다. 한 쿼리가 Hibernate 와 JDBC 양쪽에서 각각 스팬이 된다 —
# `SELECT com.heymoa.*.domain.*` · `Session.find …` · `Transaction.commit` 이 Hibernate 쪽이고,
# `SELECT postgres.<table>` 이 JDBC 쪽이다. 10분에 10,802개, server 스팬의 49% 다.
# **Hibernate 쪽만 끈다. JDBC 가 남아 실제 쿼리는 계속 보이므로 정보 손실이 없다.**
# JDBC 를 끄면 요청의 쿼리까지 사라지므로 그쪽은 안 건드린다.
ENV OTEL_INSTRUMENTATION_HIBERNATE_ENABLED=false
#
# 남은 겹은 Spring Data 다 (APP-741). 리포지토리 호출마다 `NoteJpaRepository.findById` 같은
# INTERNAL 스팬이 대개 그 아래 JDBC 스팬 하나를 감쌀 뿐이라, server 스팬의 1/3(290/s 중 98/s)이었다.
# 끄면 JDBC 스팬이 HTTP 스팬 바로 아래 붙는다. 실패한 **SQL** 의 ERROR·문장·exception 은 JDBC 스팬에
# 그대로 남는다 — 로컬에서 에이전트를 붙여 봤다. 전사 조회 한 건 16 → 9~10 스팬.
# 잃는 것: SQL 을 내기 전에 끝나는 호출(`save()` 가 flush 전에 돌아오는 경우 등)의 시간과 그 안의
# 예외. 그런 예외는 HTTP 스팬의 ERROR 와 로그로 본다.
#
# 이름이 `postgres` 뿐인 스팬도 JDBC 문장이다 — 커넥션 스팬이 아니다. 빈 문장("")은 Hikari 가
# 꺼낼 때 부르는 pgjdbc `isValid()`, `SHOW`/`SET SESSION CHARACTERISTICS …` 은 REPEATABLE_READ
# 트랜잭션의 격리수준 전환이다. 둘 다 실제 왕복이고 끄는 환경변수가 없어서 남긴다.
ENV OTEL_INSTRUMENTATION_SPRING_DATA_ENABLED=false
#
# **헬스체크(`/actuator/health`)는 여기서 못 뺀다.** 자바 에이전트에는 URL 제외 환경변수가
# 없고, 유일한 길이 `OTEL_EXPERIMENTAL_CONFIG_FILE` 의 `rule_based_routing` 샘플러다.
# 그런데 그 파일을 켜면 **환경변수 설정을 전부 대체**하는데, OTLP 헤더가 Secrets Manager 에서
# 런타임에 오므로 정적 YAML 로 못 옮긴다. 10분에 720 스팬(server 의 3%)이라 그 위험을
# 감수할 값이 아니다 — APP-648 에 남겨 둔다.
#
# **샘플러를 부모 기준이 아닌 것(`always_on`·`traceidratio` 등)으로 바꾸지 않는다.** 결제 PG 호출은 샘플링되지 않은
# 부모 아래에서 돌아 스팬이 버려지는데(`BillingPgHttpLog`), 부모를 안 보는 샘플러면 경로의 빌링키가 `url.full` 로
# 추적에 실린다. 위 설정 파일도 같은 이유로 켜지 않는다 — `OtelTraceSamplerTest` 가 지킨다.

# `-javaagent`를 JAVA_OPTS가 아니라 여기에 박는다. JAVA_OPTS로 넘기면 누군가 그 변수를
# 덮어쓰는 순간 계측이 조용히 사라지고, 관측이 멈춘 것을 관측할 방법이 없다.
ENTRYPOINT ["sh", "-c", "exec java -javaagent:/opt/otel/javaagent.jar ${JAVA_OPTS} -jar /app/app.jar"]

# CI 용입니다(APP-745). `build` 잡이 만든 jar 를 컨텍스트에서 받아 COPY 만 합니다.
# 도커 안에서 다시 컴파일하던 것이 이미지 잡 6분 중 318초였습니다.
# 🔴 CI 체크아웃에는 `build/` 가 없으므로 artifact 를 못 받으면 여기서 죽습니다. 로컬에서 이 타깃을
# 부르면 작업 트리에 남은 jar 를 그대로 씁니다 — 방금 `bootJar` 한 것인지는 부르는 쪽 몫입니다.
FROM runtime-base AS prebuilt
COPY build/libs/heymoa-server-0.0.1-SNAPSHOT.jar /app/app.jar

# 소스에서 굽습니다. **마지막 단계라 `--target` 없이 부르면 이것입니다** — 로컬·lab·compose.pair
# 와 장애복구 배치가 전부 `--target` 없이 부르므로 기본값을 바꾸면 그쪽이 깨집니다.
FROM runtime-base AS runtime
COPY --from=builder \
    /workspace/build/libs/heymoa-server-0.0.1-SNAPSHOT.jar \
    /app/app.jar
