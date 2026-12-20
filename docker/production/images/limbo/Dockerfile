FROM eclipse-temurin:25-jdk AS build
WORKDIR /build
COPY src/main/java/ src/
RUN mkdir -p classes \
    && javac --release 25 -d classes src/io/github/mebsic/limbo/*.java \
    && jar --create --file HycopyLimbo.jar --main-class io.github.mebsic.limbo.LimboServer -C classes .

FROM eclipse-temurin:25-jre
COPY --from=build /build/HycopyLimbo.jar /app/HycopyLimbo.jar
COPY start.sh /app/start.sh
USER 10001:10001
ENTRYPOINT ["/bin/sh", "/app/start.sh"]
