FROM registry.access.redhat.com/ubi9/openjdk-21:latest AS build
USER root
WORKDIR /build
COPY pom.xml .
COPY src src
RUN mvn -B -q -DskipTests package

FROM registry.access.redhat.com/ubi9/openjdk-21-runtime:latest
COPY --from=build /build/target/quarkus-app /deployments
ENV KAIDAN_DATA_DIR=/deployments/data
EXPOSE 8089
CMD ["java", "-XX:MaxRAMPercentage=75", "-jar", "/deployments/quarkus-run.jar"]
