FROM maven:3.9.16-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS builder
WORKDIR /build

COPY pom.xml ./
COPY src/ src/
# Run the full Testcontainers suite outside the image build (see README).
RUN --mount=type=cache,target=/root/.m2/repository,sharing=locked \
    mvn --batch-mode --no-transfer-progress --errors -DskipTests package

FROM eclipse-temurin:21-jre-noble AS runtime
WORKDIR /app

RUN groupadd --gid 10001 maintenix \
    && useradd --uid 10001 --gid maintenix --no-create-home --shell /usr/sbin/nologin maintenix
COPY --from=builder /build/target/*.jar /app/app.jar

ENV SPRING_PROFILES_ACTIVE=prod
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
