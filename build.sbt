import sbtassembly.MergeStrategy



inThisBuild {
  List(
    organization := "org.aulune",
    scalaVersion := scalaCompilerVersion,
    semanticdbEnabled := true,
    version := projectVersion,
    scalacOptions ++= Seq(
      "-feature",
      "-deprecation",
      "-source:future-migration",
      "-unchecked",
      "-Wnonunit-statement",
      "-Werror",
      "-Xmax-inlines:64",
    ),
    assembly / assemblyMergeStrategy := mergeStrategy,
  )
}


def mergeStrategy: String => MergeStrategy = {
  case PathList("META-INF", "services", _*) => MergeStrategy.concat
  case PathList(
         "META-INF",
         "maven",
         "org.webjars",
         "swagger-ui",
         "pom.properties") => MergeStrategy.singleOrError
  case PathList("META-INF", "resources", "webjars", "swagger-ui", _*) =>
    MergeStrategy.singleOrError
  case PathList("META-INF", file) if file.startsWith("javamail.") || file == "mailcap" || file == "mailcap.default" => MergeStrategy.concat
  case PathList("META-INF", _*) => MergeStrategy.discard
  case "module-info.class"      => MergeStrategy.discard
  case x                        => MergeStrategy.defaultMergeStrategy(x)
}


lazy val app = (project in file("."))
  .aggregate(domain, errors, migrations, application, adapters, api)
  .dependsOn(adapters, api, migrations)
  .settings(
    name := "app",
    assembly / mainClass := Some("org.aulune.authentigo.App"),
    libraryDependencies ++= http4sDeps ++ tapirDeps ++ Seq(
      "ch.qos.logback"         % "logback-classic" % logbackVersion,
      "com.github.pureconfig" %% "pureconfig-core" % pureconfigVersion,
      "org.typelevel" %% "cats-core" % catsVersion withSources () withJavadoc (),
      "org.typelevel" %% "cats-effect" % catsEffectVersion withSources () withJavadoc (),
      "tf.tofu" %% "tofu-logging-layout" % tofuVersion,
    ),
  )


lazy val domain = (project in file("domain"))
  .settings(
    name := "domain",
    libraryDependencies ++= Seq(
      "com.sanctionco.jmail" % "jmail"     % jmailVersion,
      "org.typelevel"       %% "cats-core" % catsVersion withSources () withJavadoc (),
    ),
  )


lazy val errors = (project in file("commons/errors"))
  .settings(
    name := "errors",
    libraryDependencies ++= circeDeps ++ tapirCoreDeps ++ Seq(
      "org.typelevel" %% "cats-core" % catsVersion withSources () withJavadoc (),
    ),
  )


lazy val application = (project in file("application"))
  .dependsOn(errors)
  .settings(
    name := "application",
    libraryDependencies += "tf.tofu" %% "tofu-logging-derivation" % tofuVersion,
  )


lazy val migrations = (project in file("migrations")).settings(
  name := "migrations",
  libraryDependencies ++= Seq(
    "org.liquibase" % "liquibase-core" % liquibaseVersion,
    "org.typelevel" %% "cats-effect" % catsEffectVersion withSources () withJavadoc (),
  ),
)


lazy val adapters = (project in file("adapters"))
  .dependsOn(domain, application)
  .settings(
    name := "adapters",
    libraryDependencies ++= circeDeps ++ Seq(
      "com.comcast"          %% "ip4s-core"        % ip4sVersion,
      "com.eatthepath"        % "java-otp"         % javaOtpVersion,
      "com.github.jwt-scala" %% "jwt-circe"        % jwtVersion,
      "com.nimbusds"          % "nimbus-jose-jwt"  % nimbusJoseJwtVersion,
      "org.bouncycastle"      % "bcpkix-jdk18on"   % bouncycastleVersion % Runtime,
      "de.mkammerer"          % "argon2-jvm" % argon2Version,
      "jakarta.mail"          % "jakarta.mail-api" % jakartaMailVersion,
      "org.eclipse.angus"     % "angus-mail"       % angusMailVersion % Runtime,
      "org.postgresql"        % "postgresql"       % postgresqlVersion,
      "org.tpolecat" %% "doobie-core"     % doobieVersion,
      "org.tpolecat" %% "doobie-postgres" % doobieVersion,
      "org.typelevel" %% "cats-core" % catsVersion withSources () withJavadoc (),
      "org.typelevel" %% "cats-effect" % catsEffectVersion withSources () withJavadoc (),
      "org.slf4j" % "slf4j-api" % slf4jVersion,
      "tf.tofu" %% "tofu-logging-structured" % tofuVersion,
      "tf.tofu" %% "tofu-core-ce3" % tofuVersion,
    ),
  )


lazy val api = (project in file("api"))
  .dependsOn(application)
  .settings(
    name := "api",
    libraryDependencies ++= circeDeps ++ tapirCoreDeps ++ Seq(
      "org.typelevel" %% "cats-core" % catsVersion withSources () withJavadoc (),
    ),
  )


val projectVersion = "0.1.0-SNAPSHOT"
val scalaCompilerVersion = "3.9.0"

val angusMailVersion = "2.0.4"
val argon2Version = "2.12"
val bouncycastleVersion = "1.83"
val catsEffectVersion = "3.6.3"
val catsVersion = "2.13.0"
val circeGenericExtras = "0.14.5-RC1"
val circeVersion = "0.14.14"
val doobieVersion = "1.0.0-RC9"
val ip4sVersion = "3.6.0"
val jakartaMailVersion = "2.1.3"
val javaOtpVersion = "1.0.0"
val jmailVersion = "2.2.2"
val jwtVersion = "11.0.2"
val liquibaseVersion = "4.29.2"
val http4sVersion = "0.23.30"
val tofuVersion = "0.13.7"
val logbackVersion = "1.5.18"
val nimbusJoseJwtVersion = "10.4.2"
val postgresqlVersion = "42.7.7"
val pureconfigVersion = "0.17.9"
val slf4jVersion = "2.0.17"
val tapirVersion = "1.11.40"

resolvers += Resolver.sonatypeCentralSnapshots

val http4sDeps = Seq(
  "org.http4s" %% "http4s-ember-server",
  "org.http4s" %% "http4s-dsl",
  "org.http4s" %% "http4s-circe",
).map(_ % http4sVersion)

val circeDeps = Seq(
  "io.circe" %% "circe-core",
  "io.circe" %% "circe-generic",
  "io.circe" %% "circe-parser",
).map(_ % circeVersion) ++ Seq(
  "io.circe" %% "circe-generic-extras" % circeGenericExtras,
)

val tapirCoreDeps = Seq(
  "com.softwaremill.sttp.tapir" %% "tapir-core",
  "com.softwaremill.sttp.tapir" %% "tapir-json-circe",
).map(_ % tapirVersion)

val tapirDeps = tapirCoreDeps ++ Seq(
  "com.softwaremill.sttp.tapir" %% "tapir-http4s-server",
  "com.softwaremill.sttp.tapir" %% "tapir-openapi-docs",
  "com.softwaremill.sttp.tapir" %% "tapir-swagger-ui",
  "com.softwaremill.sttp.tapir" %% "tapir-swagger-ui-bundle",
).map(_ % tapirVersion)
