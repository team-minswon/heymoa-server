# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk AS builder

WORKDIR /workspace

COPY gradlew .
COPY gradle ./gradle
COPY settings.gradle.kts build.gradle.kts ./
COPY src ./src

RUN chmod +x gradlew
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew bootJar --no-daemon

FROM eclipse-temurin:21-jre AS runtime

WORKDIR /app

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

ADD --chmod=644 \
    https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/${OTEL_AGENT_VERSION}/opentelemetry-javaagent.jar \
    /opt/otel/javaagent.jar

# 검증을 빌드 단계에서 끊는다. 런타임에 확인하면 이미 기동에 실패한 뒤다.
RUN echo "${OTEL_AGENT_SHA256}  /opt/otel/javaagent.jar" | sha256sum -c -

COPY --from=builder \
    /workspace/build/libs/heymoa-server-0.0.1-SNAPSHOT.jar \
    /app/app.jar

# `-javaagent`를 JAVA_OPTS가 아니라 여기에 박는다. JAVA_OPTS로 넘기면 누군가 그 변수를
# 덮어쓰는 순간 계측이 조용히 사라지고, 관측이 멈춘 것을 관측할 방법이 없다.
ENTRYPOINT ["sh", "-c", "exec java -javaagent:/opt/otel/javaagent.jar ${JAVA_OPTS} -jar /app/app.jar"]
