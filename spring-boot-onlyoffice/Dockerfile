# 前端通过锁文件构建，仅将 Vite 产物嵌入 Spring Boot。@author WangYunL
FROM node:22-bookworm-slim AS frontend-build
WORKDIR /build/onlyoffice-vue3
RUN npm install --global pnpm@12.4.1
COPY onlyoffice-vue3/package.json onlyoffice-vue3/pnpm-lock.yaml onlyoffice-vue3/pnpm-workspace.yaml ./
RUN pnpm install --frozen-lockfile
COPY onlyoffice-vue3/ ./
RUN pnpm run build

FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /build/spring-boot-onlyoffice
COPY spring-boot-onlyoffice/pom.xml pom.xml
COPY spring-boot-onlyoffice/src/main src/main
COPY --from=frontend-build /build/onlyoffice-vue3/dist ../onlyoffice-vue3/dist
RUN mvn -B -DskipTests -Dmaven.compiler.release=8 package

FROM eclipse-temurin:8-jre
WORKDIR /app
RUN mkdir /app/data && chown -R 10001:10001 /app
COPY --from=build /build/spring-boot-onlyoffice/target/onlyoffice-java-1.0.0.jar /app/onlyoffice-java.jar
USER 10001:10001
EXPOSE 8095
ENTRYPOINT ["java", "-jar", "/app/onlyoffice-java.jar"]
