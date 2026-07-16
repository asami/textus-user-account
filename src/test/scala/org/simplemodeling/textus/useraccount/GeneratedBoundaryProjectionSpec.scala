package org.simplemodeling.textus.useraccount

import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.http.{StaticFormAppRenderer, WebSchemaResolver}
import org.goldenport.cncf.openapi.OpenApiProjector
import org.goldenport.cncf.projection.HelpProjection
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.record.Record
import org.goldenport.schema.DataConfidentiality
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.useraccount.datatype.UserAccountExternalSubjectId

/*
 * @since   Jul. 16, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class GeneratedBoundaryProjectionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "User Account generated boundary projections" should {
    "preserve one external subject contract from datastore encoding through Form, REST, and Help" in {
      Given("the generated external subject scalar and automatic searchUserAccount operation")
      val component = _component()
      val subsystem = component.subsystem.getOrElse(fail("User Account subsystem is missing"))
      val servicename = UserAccountComponent.EntityService.name
      val operationname = UserAccountComponent.EntityService.SearchUserAccountOperation.name
      val parameter = UserAccountComponent.EntityService.SearchUserAccountOperation.
        specification.request.parameters.find(_.name == "externalSubjectId").getOrElse(
          fail("searchUserAccount externalSubjectId parameter is missing")
        )
      val minlength = parameter.web.validation.minLength.getOrElse(fail("externalSubjectId minimum length is missing"))
      val maxlength = parameter.web.validation.maxLength.getOrElse(fail("externalSubjectId maximum length is missing"))
      val subjectid = UserAccountExternalSubjectId("issuer:subject-42")

      When("the scalar and standard CNCF boundary projectors consume the generated contract")
      val restored = UserAccountExternalSubjectId.createC(Record.dataAuto("value" -> subjectid.toDataStore())).TAKE
      val form = StaticFormAppRenderer().
        renderOperationForm(subsystem, component.name, servicename, operationname).
        map(_.body).
        getOrElse(fail("searchUserAccount form is missing"))
      val subjectcontrol = _control(form, "externalSubjectId")
      val openapi = OpenApiProjector.forSubsystem(subsystem)
      val help = HelpProjection.projectModel(
        component,
        Some(s"${component.name}.$servicename.$operationname")
      )

      Then("validation and datastore encoding preserve the nominal external subject value")
      restored shouldBe subjectid
      restored.toDataStore() shouldBe "issuer:subject-42"
      UserAccountExternalSubjectId.createC("").isFaillure shouldBe true

      And("Form uses the same optional field and canonical length range")
      subjectcontrol should include ("""name="externalSubjectId"""")
      subjectcontrol should include (s"""minlength="$minlength"""")
      subjectcontrol should include (s"""maxlength="$maxlength"""")
      subjectcontrol should not include (" required")

      And("REST OpenAPI preserves the same semantic datatype, constraints, and confidentiality")
      openapi should include (
        "\"externalSubjectId\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":512," +
          "\"x-textus-datatype\":\"UserAccountExternalSubjectId\"," +
          "\"x-textus-confidentiality\":\"personal\"}"
      )

      And("Help derives the same multiplicity and constraints from the generated parameter")
      help.details("argumentDetails").contains(
        s"externalSubjectId: ${parameter.datatype.name} ${parameter.multiplicity.mark} " +
          s"[min-length=$minlength, max-length=$maxlength]"
      ) shouldBe true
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
