package org.simplemodeling.textus.useraccount

import java.nio.file.{Files, Path}
import io.circe.parser.parse
import org.goldenport.cncf.CncfVersion
import org.goldenport.record.{Record, RecordFormat}
import org.goldenport.record.io.RecordSourceLoader
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.statemachine.CollectionTransitionRuleProvider
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/*
 * @since   Oct. 31, 2026
 *  version Nov.  5, 2026
 * @version Dec. 17, 2026
 */
final class GeneratedRuntimeCompatibilitySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "User Account development runtime compatibility" should {
    "bootstrap the native factory with every declared lifecycle edge on the selected CNCF runtime" in {
      Given("the ordinary generated UserAccount factory and the selected CNCF runtime")
      val subsystem = Subsystem(
        name = "user-account-generated-runtime-compatibility",
        configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
      )
      val expected = Set(
        (Some("provisional"), "promoteToFormalRegistration", Some("formal")),
        (Some("provisional"), "suspend", Some("suspended")),
        (Some("registered"), "suspend", Some("suspended")),
        (Some("formal"), "suspend", Some("suspended")),
        (Some("suspended"), "restore", Some("registered"))
      )

      When("the native factory bootstraps and exposes its generated transition plans")
      val components = ComponentFactory.create(ComponentCreate(subsystem, ComponentOrigin.Main))
      components.foreach(component => subsystem.add(component))
      val component = components.head
      val rules = component match {
        case provider: CollectionTransitionRuleProvider =>
          provider.stateMachineTransitionRules
        case _ =>
          fail("the native component should expose the transition rule provider contract")
      }

      Then("the runtime links the complete account graph with the current plan contract")
      CncfVersion.current shouldBe UserAccountBuildInputs.cncfVersion
      components should have size 1
      component.componentId.name shouldBe "org.simplemodeling.textus.UserAccount"
      rules should have size 5
      rules.map(rule => (rule.fromState, rule.eventName, rule.toState)).toSet shouldBe expected
      rules.foreach { rule =>
        rule.plan.exitActions shouldBe empty
        rule.plan.transitionActions shouldBe empty
        rule.plan.entryActions shouldBe empty
      }
    }

    "retain generation provenance for the selected runtime pair and SimpleModeler backend" in {
      Given("ordinary generation has written its provenance for the authored CML")
      val path = Path.of("target/cozy/generation-provenance.json")

      When("the retained generation manifest is interpreted")
      val provenance = parse(Files.readString(path)).fold(error => fail(error.message), identity)
      val cursor = provenance.hcursor

      Then("the manifest identifies the selected runtime, SimpleModeler 1.1.29 backend and actual generator inputs")
      cursor.get[String]("schemaVersion") shouldBe Right("cozy.generation-provenance.v2")
      cursor.downField("target").get[String]("cncfVersion") shouldBe Right(UserAccountBuildInputs.cncfVersion)
      cursor.downField("generator").get[String]("cozyVersion") shouldBe Right(UserAccountBuildInputs.cozyVersion)
      cursor.downField("generator").get[String]("simpleModelerBackendVersion") shouldBe Right("1.1.29")
      cursor.downField("generator").get[String]("simpleModelingModelVersion") shouldBe Right("0.2.2")
      val sources = cursor.get[Vector[io.circe.Json]]("sources").fold(
        error => fail(error.message), identity
      )
      sources.map(_.hcursor.get[String]("identity")) shouldBe Vector(Right("src/main/cozy/user-account.cml"))
      val artifacts = cursor.downField("output").get[Vector[io.circe.Json]]("artifacts").fold(
        error => fail(error.message), identity
      )
      val sourceartifacts = sources.head.hcursor.downField("output").get[Vector[io.circe.Json]]("artifacts").fold(
        error => fail(error.message), identity
      )
      Vector(artifacts, sourceartifacts).foreach { outputs =>
        outputs should not be empty
        outputs.flatMap(_.hcursor.get[String]("path").toOption).exists(
          _.endsWith("/org/simplemodeling/textus/useraccount/UserAccountComponent.scala")
        ) shouldBe true
      }
    }
  }
}

private[useraccount] object UserAccountBuildInputs {
  private lazy val project = RecordSourceLoader.load(
    Files.readString(Path.of("project.yaml")), RecordFormat.Yaml
  ).toOption.getOrElse(sys.error("Invalid project.yaml"))

  private def required(path: String*): String =
    path.foldLeft(Option(project): Option[Any]) {
      case (Some(record: Record), key) => record.getAny(key)
      case _ => None
    }.collect { case value: String if value.trim.nonEmpty => value }
      .getOrElse(sys.error("Missing project.yaml value: " + path.mkString(".")))

  lazy val componentVersion = required("project", "component", "version")
  lazy val cncfVersion = required("generation", "versions", "cncf")
  lazy val cozyVersion = required("build", "cozyVersion")
}
