# jar は CPU に依存しないので、ビルドは手元の CPU のまま行う (別の CPU 向けに作るときも、Maven をエミュレーションしない)
FROM --platform=$BUILDPLATFORM registry.access.redhat.com/ubi9/openjdk-21:latest AS build
USER root
WORKDIR /build
COPY pom.xml .
COPY src src
RUN mvn -B -q -DskipTests package

FROM registry.access.redhat.com/ubi9/openjdk-21-runtime:latest
COPY --from=build /build/target/quarkus-app /deployments
ENV GANGI_DATA_DIR=/deployments/data
EXPOSE 8089
# root で動かさない（ベースイメージの利用者を明示する）
USER 185
# HttpClient の作業領域は既定で 16KB。返事待ちの接続が増えると大きく効くので、4KB にする
CMD ["java", "-XX:MaxRAMPercentage=75", "-Djdk.httpclient.bufsize=4096", "-jar", "/deployments/quarkus-run.jar"]
