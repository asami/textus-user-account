package org.simplemodeling.textus.useraccount

import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.http.{StaticFormAppRenderer, WebSchemaResolver}
import org.goldenport.cncf.openapi.OpenApiProjector
import org.goldenport.cncf.projection.HelpProjection
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.schema.DataConfidentiality
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/*
 * @since   Jul. 16, 2026
 * @version Jul. 21, 2026
 * @author  ASAMI, Tomoharu
 */
final class GeneratedBoundaryProjectionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "User Account generated boundary projections" should {
    "keep searchUserAccount focused on account-core fields rather than profile or federation-link details" in {
      Given("the automatic searchUserAccount operation generated from the narrowed UserAccount core")
      val component = _component()
      val subsystem = component.subsystem.getOrElse(fail("User Account subsystem is missing"))
      val servicename = UserAccountComponent.EntityService.name
      val operationname = UserAccountComponent.EntityService.SearchUserAccountOperation.name
      val parameters = UserAccountComponent.EntityService.SearchUserAccountOperation.specification.request.parameters

      When("the standard CNCF boundary projectors consume the generated contract")
      val form = StaticFormAppRenderer().
        renderOperationForm(subsystem, component.name, servicename, operationname).
        map(_.body).
        getOrElse(fail("searchUserAccount form is missing"))
      val openapi = OpenApiProjector.forSubsystem(subsystem)
      val help = HelpProjection.projectModel(
        component,
        Some(s"${component.name}.$servicename.$operationname")
      )

      Then("entity search metadata excludes external-subject federation fields from the account core")
      parameters.map(_.name) should not contain "externalSubjectId"
      parameters.map(_.name) should contain ("locale")
      parameters.map(_.name) should contain ("timeZone")

      And("Form and REST projections do not leak external-subject linkage into searchUserAccount")
      form should not include """name="externalSubjectId""""
      form should include ("""name="locale"""")
      form should include ("""name="timeZone"""")
      openapi should not include "\"externalSubjectId\""
      openapi should include ("\"locale\"")
      openapi should include ("\"timeZone\"")

      And("Help output stays aligned with the narrowed federation boundary")
      help.details("argumentDetails").contains("externalSubjectId:") shouldBe false
      help.details("argumentDetails").contains("locale:") shouldBe false
      help.details("argumentDetails").contains("timeZone:") shouldBe false
    }

    "keep persisted hashes outside descriptive display and redact them by generated confidentiality" in {
      Given("the generated Credential schema containing its persisted password hash")
      val schema = entity.Credential.schema
      val passwordhash = schema.columns.find(_.name.value == "passwordHash").getOrElse(
        fail("Credential passwordHash schema column is missing")
      )

      When("the standard Web projection consumes the generated schema")
      val webfield = WebSchemaResolver.fromSchema(schema).find(_.name == "passwordHash").getOrElse(
        fail("Credential passwordHash Web field is missing")
      )

      Then("the persisted opaque value remains a nominal secret rather than descriptive text")
      passwordhash.domain.datatype.name shouldBe "UserAccountPasswordHash"
      passwordhash.confidentiality shouldBe DataConfidentiality.Secret
      schema.columns.find(_.name.value == "descriptiveAttributes").map(_.confidentiality) shouldBe
        Some(DataConfidentiality.Public)

      And("generic diagnostics redact it and Web accepts it only through a secret control")
      passwordhash.confidentiality.shouldRedactByDefault shouldBe true
      webfield.confidentiality shouldBe DataConfidentiality.Secret
      webfield.controlType shouldBe "password"
    }

    "keep Credential password-only and free from federation-link fields" in {
      Given("the generated Credential schema")
      val schema = entity.Credential.schema

      When("the local-secret boundary is inspected directly")
      val names = schema.columns.map(_.name.value)

      Then("Credential stays focused on local secret material and owner linkage")
      names should contain ("userAccountId")
      names should contain ("passwordHash")

      And("future federation-link fields are excluded from Credential")
      names should not contain "provider"
      names should not contain "externalSubject"
      names should not contain "externalEmail"
      names should not contain "emailVerifiedAt"
      names should not contain "linkedAt"
      names should not contain "lastAuthenticatedAt"
      names should not contain "revokedAt"
    }
  }

  private def _component(): Component = {
    val subsystem = Subsystem(
      name = "user-account-boundary-projection-spec",
      configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
    )
    val component = ComponentFactory.create(ComponentCreate(subsystem, ComponentOrigin.Main)).head
    subsystem.add(component)
    subsystem.components.find(_.name == UserAccountComponent.name).getOrElse(
      fail("User Account component is missing")
    )
  }

  private def _control(form: String, name: String): String =
    form.linesIterator.find(_.contains(s"""name="$name"""")).getOrElse(
      fail(s"$name form control is missing")
    )
}
