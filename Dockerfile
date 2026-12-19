# syntax=docker/dockerfile:1
#
# The one container image (implementation guide §5.6): the server, with the staff web and the ops
# console it serves (ADR-035).
# It packages what CI has already built and tested, so build those first:
#
#   ./gradlew :server:bootJar && pnpm build:web
#   docker build --tag labos-server .
#
# The same image applies the migrations, as a one-off task before a release starts, with the
# owner role's credentials that the server itself never has:
#
#   docker run --rm --env LABOS_DB_URL --env LABOS_DB_OWNER_USER --env LABOS_DB_OWNER_PASSWORD \
#     labos-server java -cp labos-server.jar com.labos.Migrations
#
# A restore drill checks a restored database the same way, with the server's own configuration
# (ADR-097):
#
#   docker run --rm --env-file server.env labos-server \
#     java -cp labos-server.jar com.labos.RestoreCheck --labos.platform.restore-check.failed-at=<time>
#
# The image holds no secrets: configuration and credentials come from the environment.

ARG JRE_IMAGE=eclipse-temurin:25-jre-noble@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd

FROM ${JRE_IMAGE} AS layers
WORKDIR /build
COPY server/build/libs/labos-server.jar .
# Splits the jar into layers, so a release that changes only the application reuses the rest.
RUN java -Djarmode=tools -jar labos-server.jar extract --layers --destination extracted

FROM ${JRE_IMAGE}
# The base image's security fixes can lag Ubuntu's, so the image takes them when it is built. CI
# builds it once and every environment runs that same digest.
RUN apt-get update \
    && apt-get upgrade --yes --no-install-recommends \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 10001 labos \
    && useradd --system --uid 10001 --gid labos --no-create-home --shell /usr/sbin/nologin labos
WORKDIR /app
COPY --from=layers /build/extracted/dependencies/ ./
COPY --from=layers /build/extracted/spring-boot-loader/ ./
COPY --from=layers /build/extracted/snapshot-dependencies/ ./
COPY --from=layers /build/extracted/application/ ./
COPY web/apps/staff-web/dist/ staff-web/
COPY web/apps/ops-console/dist/ ops-console/
ENV LABOS_STAFF_WEB_LOCATION=file:/app/staff-web/ \
    LABOS_OPS_CONSOLE_LOCATION=file:/app/ops-console/ \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
USER labos:labos
EXPOSE 8080
CMD ["java", "-jar", "labos-server.jar"]
