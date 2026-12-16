ARG ALPINE_TAG=3.22
ARG JDK_TAG=21.0.13.1_2
ARG JRE_TAG=21.0.8_9
ARG SBT_TAG=1.13.2
ARG SCALA_TAG=3.9.0


FROM docker.io/sbtscala/scala-sbt:eclipse-temurin-${JDK_TAG}_${SBT_TAG}_${SCALA_TAG} AS build
WORKDIR /build
COPY project ./project
COPY build.sbt .
RUN sbt update

COPY domain ./domain
COPY commons ./commons
COPY migrations ./migrations
COPY application ./application
COPY adapters ./adapters
COPY api ./api
COPY src ./src
RUN sbt app/assembly && cp target/scala-*/*-assembly-*.jar /build/app.jar


FROM docker.io/library/eclipse-temurin:${JRE_TAG}-jre-alpine-${ALPINE_TAG} AS runtime
RUN apk add --no-cache argon2-libs
WORKDIR /usr/app
COPY --from=build /build/app.jar ./app.jar
ENTRYPOINT ["java", "-jar", "app.jar"]

LABEL authors="ashgoldofficial"
