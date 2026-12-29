FROM registry.access.redhat.com/ubi9/openjdk-21:latest AS build
USER root
WORKDIR /build
COPY pom.xml .
COPY src src
RUN mvn -B -q -DskipTests package

FROM registry.access.redhat.com/ubi9/openjdk-21-runtime:latest
COPY --from=build /build/target/quarkus-app /deployments
EXPOSE 8091
# root で動かさない（ベースイメージの利用者を明示する）
USER 185
CMD ["java", "-Xmx256m", "-jar", "/deployments/quarkus-run.jar"]
