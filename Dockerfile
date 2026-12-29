FROM gradle:8.13-jdk17 AS build
WORKDIR /project
COPY settings.gradle.kts build.gradle.kts ./
COPY src/main ./src/main
RUN gradle --no-daemon --max-workers=2 -Pkotlin.compiler.execution.strategy=in-process installDist

FROM eclipse-temurin:17-jre-jammy
WORKDIR /srv
COPY --from=build /project/build/install/call-receipt/lib/ ./lib/
RUN echo /srv/lib/*.jar | tr ' ' ':' > /srv/classpath && \
    java -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xmx224m -XX:ActiveProcessorCount=1 \
    -XX:ArchiveClassesAtExit=/srv/boot.jsa -cp "$(cat /srv/classpath)" callreceipt.ServerKt --train-classes \
    && test -s /srv/boot.jsa && chmod 444 /srv/boot.jsa
USER 10001:10001
ENV BIND_HOST=0.0.0.0 PORT=10000
EXPOSE 10000
CMD ["sh", "-ec", ": \"${JUDGE_USER:?Missing judge username}\" \"${JUDGE_PASS:?Missing judge password}\"; export PUBLIC_ORIGIN=\"${PUBLIC_ORIGIN:-${RENDER_EXTERNAL_URL:?Missing HTTPS origin}}\"; exec java -XX:TieredStopAtLevel=1 -XX:SharedArchiveFile=/srv/boot.jsa -Xms96m -Xmx224m -XX:+UseSerialGC -XX:ActiveProcessorCount=1 -XX:+ExitOnOutOfMemoryError -cp \"$(cat /srv/classpath)\" callreceipt.ServerKt"]
