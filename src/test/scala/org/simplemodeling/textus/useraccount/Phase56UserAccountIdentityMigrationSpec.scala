package org.simplemodeling.textus.useraccount

import java.nio.file.{Files, Path}

import io.circe.parser.parse
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentDescriptorLoader, ComponentOrigin}
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
import org.goldenport.cncf.subsystem.Subsystem
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/*
 * @since   Aug.  8, 2026
 *  version Aug. 21, 2026
 *  version Oct. 31, 2026
 *  version Nov.  5, 2026
 * @version Dec. 17, 2026
 * @author  ASAMI, Tomoharu
 */
final class Phase56UserAccountIdentityMigrationSpec
    extends AnyWordSpec
    with Matchers
    with GivenWhenThen {
  private val _e1 = afterWord(
    "in spec:phase-56-component-identity-project-contract, example:E1, rules:CID07-R2, phase:56, slice:CID-07B"
  )

  "User Account canonical CAR authoring" should {
    "derive every build and runtime identity surface from namespace plus local ID" must _e1 {
      "retain one canonical identity from project source through descriptor, ABI, and generated Core" in {
        Given("E1 Spec: /Users/asami/src/dev2025/cloud-native-component-framework/docs/phase/phase-56.md; Rules: CID07-R2; Example: E1; canonical User Account project, source CAR evidence, and generated component")
        val root = Path.of("").toAbsolutePath.normalize
        val projecttext = Files.readString(root.resolve("project.yaml"))
        val descriptorpath = root.resolve("src/main/car/component-descriptor.json")
        val abipath = root.resolve("src/main/car/abi-manifest.json")

        When("E1 the CNCF descriptor loader, ABI decoder, and generated factory materialize the authored CAR")
        val descriptors = ComponentDescriptorLoader.load(descriptorpath).TAKE
        val abi = parse(Files.readString(abipath)).fold(error => fail(error.message), identity)
        val component = _component()

        Then("E1 project.yaml retains canonical namespace and local ID authority with compatible derived metadata")
        projecttext should include ("  namespace: org.simplemodeling.textus")
        projecttext should include ("  id: UserAccount")
        projecttext should not include ("  organization: org.textus")
        projecttext should include ("  name: textus-user-account")
        projecttext should include ("  scalaPackage: org.simplemodeling.textus.useraccount")
        projecttext should include ("    name: UserAccount")
        projecttext should include ("    className: UserAccountComponent")

        And("E1 schema-3 source descriptor retains the selected development coordinate")
        descriptors.map(_.schemaVersion) shouldBe Vector(Some(3))
        descriptors.flatMap(_.componentId.map(_.namespace.value)) shouldBe Vector("org.simplemodeling.textus")
        descriptors.flatMap(_.componentId.map(_.localId.value)) shouldBe Vector("UserAccount")
        descriptors.map(_.version) shouldBe Vector(Some(UserAccountBuildInputs.componentVersion))

        And("E1 ABI v2 carries the canonical component coordinate without a legacy CAR identity object")
        val cursor = abi.hcursor
        cursor.get[String]("format") shouldBe Right("cozy.car.abi-manifest.v2")
        cursor.downField("component").get[String]("namespace") shouldBe Right("org.simplemodeling.textus")
        cursor.downField("component").get[String]("id") shouldBe Right("UserAccount")
        cursor.downField("component").get[String]("version") shouldBe Right(UserAccountBuildInputs.componentVersion)
        cursor.downField("car").focus shouldBe None
        cursor.downField("abi").downField("exports").downField("components").downArray
          .get[String]("namespace") shouldBe Right("org.simplemodeling.textus")
        cursor.downField("abi").downField("exports").downField("components").downArray
          .get[String]("id") shouldBe Right("UserAccount")

        And("E1 the generated runtime Core uses the qualified identity while presentation stays compatible")
        component.componentId.name shouldBe "org.simplemodeling.textus.UserAccount"
        component.displayName shouldBe "Textus User Account"
        component.artifactMetadata.map(_.name) shouldBe Some("textus-user-account")
      }
    }
  }

  private def _component(): Component = {
    val subsystem = Subsystem(
      name = "phase56-user-account-identity-migration-spec",
      configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
    )
    val component = ComponentFactory.create(ComponentCreate(subsystem, ComponentOrigin.Main)).head
    subsystem.add(component)
    component
  }
}
