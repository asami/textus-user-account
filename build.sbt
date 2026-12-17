import org.goldenport.cozy.CozyPlugin.autoImport._
import org.goldenport.cozy.CozyProjectIdentityEvidence
import sbt.Keys.*

lazy val projectIdentityEvidence = settingKey[CozyProjectIdentityEvidence]("Admitted project.yaml component identity evidence")

lazy val root = project
  .in(file("."))
  .enablePlugins(org.goldenport.cozy.CozyPlugin)
  .settings(
    projectIdentityEvidence := UserAccountProjectYamlBuild.admitted(cozyProjectMetadata.value, scalaBinaryVersion.value),
    organization := UserAccountProjectYamlBuild.organization(projectIdentityEvidence.value),
    moduleName := UserAccountProjectYamlBuild.moduleName(projectIdentityEvidence.value),
    name := moduleName.value,
    version := UserAccountProjectYamlBuild.version(projectIdentityEvidence.value),
    scalaVersion := UserAccountProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "build.scalaVersion"),
    useCoursier := false,

    resolvers += Resolver.defaultLocal,
    resolvers += Resolver.file("Local Ivy", file(Path.userHome.absolutePath + "/.ivy2/local"))(Resolver.ivyStylePatterns),
    resolvers += "Local Maven Repository" at ("file://" + Path.userHome.absolutePath + "/.m2/repository"),
    resolvers += "SimpleModeling.org" at "https://www.simplemodeling.org/repository/maven",
    libraryDependencies ++= UserAccountProjectYamlBuild.dependencies(cozyProjectMetadata.value),

    cozyGeneratorBackend := "cozy",
    cozyTargetDir := (Compile / sourceManaged).value / "scala",
    cozyDelegateProjectDir := None,
    cozyDelegateCommand := Seq(
      "cozy", "--runtime",
      UserAccountProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "build.cozyVersion")
    ),
    scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked"),
    cozyGenerationVersionOverrides ++= Map(
      "generation.versions.cncf" -> UserAccountProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "generation.versions.cncf"),
      "generation.versions.cozy" -> UserAccountProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "build.cozyVersion"),
      "generation.versions.simplemodeling-model" -> UserAccountProjectYamlBuild.requiredValue(
        cozyProjectMetadata.value, "generation.versions.simplemodeling-model"
      )
    ),
    versionScheme := Some("early-semver"),
    Test / fork := false,
    cozyCarName := UserAccountProjectYamlBuild.carBaseName(projectIdentityEvidence.value),
    cozyManifestMetadata ++= UserAccountProjectYamlBuild.manifestMetadata(projectIdentityEvidence.value)
  )
