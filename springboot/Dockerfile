FROM node:22-bookworm-slim AS node

FROM eclipse-temurin:21-jdk-noble AS build
COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY --from=node /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/npm
RUN ln -s /usr/local/lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm

WORKDIR /build
COPY springboot/gradlew springboot/build.gradle springboot/settings.gradle springboot/
COPY springboot/gradle/ springboot/gradle/
COPY springboot/src/ springboot/src/
COPY flowgram-demo/ flowgram-demo/
RUN --mount=type=cache,target=/root/.gradle \
    springboot/gradlew -p springboot --no-daemon test bootJar

FROM eclipse-temurin:21-jre-noble
WORKDIR /app
RUN install -d -o 10001 -g 10001 /data
COPY --from=build /build/springboot/build/libs/vision-0.0.1.jar /app/vision.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/vision.jar"]
