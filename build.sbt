import org.goldenport.cozy.CozyPlugin.autoImport._
import sbt.Keys.*

lazy val root = project
  .in(file("."))
  .enablePlugins(org.goldenport.cozy.CozyPlugin)
  .settings(
    organization := UserAccountProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "project.organization"),
    name := UserAccountProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "project.name"),
    version := UserAccountProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "project.component.version"),
    scalaVersion := UserAccountProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "build.scalaVersion"),
    useCoursier := false,

    resolvers += Resolver.defaultLocal,
    resolvers += Resolver.file("Local Ivy", file(Path.userHome.absolutePath + "/.ivy2/local"))(Resolver.ivyStylePatterns),
    resolvers += "Local Maven Repository" at ("file://" + Path.userHome.absolutePath + "/.m2/repository"),
    resolvers += "SimpleModeling.org" at "https://www.simplemodeling.org/repository/maven",
    libraryDependencies ++= UserAccountProjectYamlBuild.dependencies(cozyProjectMetadata.value),

    cozyGeneratorBackend := "cozy",
    cozyDelegateProjectDir := None,
    cozyDelegateCommand := Seq("cozy"),
    scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked"),
    cozyGenerationVersionOverrides += "generation.versions.cncf" -> "0.5.2-SNAPSHOT",
    versionScheme := Some("early-semver"),
    Test / fork := false,
    cozyManifestMetadata ++=
      cozyProjectMetadata.value.mapUnder("packaging.car.manifest_metadata") ++
        Map("component" -> UserAccountProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "project.component.name"))
  )
