FROM eclipse-temurin:25-jdk AS agent-stage

ARG OTEL_JAVA_AGENT_VERSION=2.18.1

WORKDIR /otelagent

ADD https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v${OTEL_JAVA_AGENT_VERSION}/opentelemetry-javaagent.jar ./opentelemetry-javaagent.jar

FROM eclipse-temurin:25-jdk AS app-stage

WORKDIR /app

ARG JAR_FILE=build/libs/realillust-server-0.0.1-SNAPSHOT.jar

COPY ${JAR_FILE} app.jar
COPY --from=agent-stage /otelagent /otelagent

ENV JAVA_OPTS="-Xms512m -Xmx1536m"

ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS} -javaagent:/otelagent/opentelemetry-javaagent.jar -jar /app/app.jar"]
