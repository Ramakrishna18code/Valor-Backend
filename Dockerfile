FROM maven:3.9-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build

WORKDIR /workspace

COPY pom.xml .
COPY src ./src

# The complete test suite runs in Maven verification/CI. Keeping test compilation
# here catches source/type errors without duplicating resource-heavy Spring tests.
RUN mvn -B package -DskipTests

FROM eclipse-temurin:21.0.13.1_2-jre-noble@sha256:d8c4be3c3bfbb003cf84ce7ad32dd73533cee8f21bd8a0a1f9a38eaddcdfd443
ENV JAVA_TOOL_OPTIONS="-XX:+UnlockDiagnosticVMOptions -XX:-UseBASE64Intrinsics"
ENV SPRING_PROFILES_ACTIVE=prod
WORKDIR /app
RUN mkdir -p /app/data/profile-photos && chown -R 10001:10001 /app
COPY --from=build --chown=10001:10001 /workspace/target/valor-backend-0.0.1-SNAPSHOT.jar /app/app.jar

USER 10001:10001

EXPOSE 8081

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
