package org.simplemodeling.textus.useraccount

import org.goldenport.datatype.{Password, Token}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.schema.{DataConfidentiality, Multiplicity, WebValidationHints}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.useraccount.value.UserLogin

/*
 * @since   Jul. 16, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class OperationContractSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "UserAccount generated operation contract" should {
    "preserve every service signature after canonical Value migration" in {
      Given("the generated UserAccount component")
      val component = UserAccountComponent()
      val expected = Vector(
        _contract("provisionalRegistration", "COMMAND", "UserProvisionalRegistration", "UserProvisionalRegistrationResult"),
        _contract("register", "COMMAND", "UserRegister", "UserRegisterResult"),
        _contract("promoteToFormalRegistration", "COMMAND", "UserPromoteToFormalRegistration", "UserPromoteToFormalRegistrationResult"),
        _contract("login", "COMMAND", "UserLogin", "UserLoginResult"),
        _contract("logout", "COMMAND", "UserLogout", "UserLogoutResult"),
        _contract("logoutAll", "COMMAND", "UserLogoutAll", "UserLogoutResult"),
        _contract("refreshAccessToken", "COMMAND", "UserRefreshAccessToken", "UserLoginResult"),
        _contract("changePassword", "COMMAND", "UserChangePassword", "UserChangePasswordResult"),
        _contract("verifyMyEmail", "COMMAND", "UserVerifyMyEmail", "UserVerifyMyEmailResult"),
        _contract("verifyMyPhone", "COMMAND", "UserVerifyMyPhone", "UserVerifyMyPhoneResult"),
        _contract("requestPasswordReset", "COMMAND", "UserRequestPasswordReset", "UserChangePasswordResult"),
        _contract("confirmPasswordReset", "COMMAND", "UserConfirmPasswordReset", "UserChangePasswordResult"),
        _contract("enrollTwoFactor", "COMMAND", "UserEnrollTwoFactor", "UserVerifyMyEmailResult"),
        _contract("verifyTwoFactorLogin", "COMMAND", "UserVerifyTwoFactorLogin", "UserLoginResult"),
        _contract("getMyAccount", "QUERY", "UserGetMyAccount", "UserAccountResult"),
        _contract("lookupUserByLoginName", "QUERY", "UserLookupByLoginName", "UserAccountResult"),
        _contract("createUserAccount", "COMMAND", "AdminCreateUserAccount", "AdminCreateUserAccountResult"),
        _contract("updateUserStatus", "COMMAND", "AdminUpdateUserStatus", "AdminUpdateUserStatusResult"),
        _contract("deleteUserAccount", "COMMAND", "AdminDeleteUserAccount", "AdminDeleteUserAccountResult"),
        _contract("listUserAccounts", "QUERY", "AdminListUserAccounts", "AdminListUserAccountsResult")
      )

      When("the complete generated runtime operation surface is inspected")
      val actual = component.operationDefinitions.filter { operation =>
        operation.inputValueKind == "COMMAND_VALUE" || operation.inputValueKind == "QUERY_VALUE"
      }.map { operation =>
        OperationContract(
          operation.name,
          operation.kind,
          operation.inputType,
          operation.outputType,
          operation.inputValueKind
        )
      }

      Then("it contains exactly the authored signatures and canonical input roles")
      actual should have size expected.size
      actual should contain theSameElementsAs expected
    }

    "use the entity semantic types for matching operation fields" in {
      Given("the generated account entity and operation metadata")
      val component = UserAccountComponent()

      When("matching entity and operation fields are compared")
      val registerlogin = _parameter_datatype(component, "register", "loginName")
      val lookuplogin = _parameter_datatype(component, "lookupUserByLoginName", "loginName")
      val suspensionreason = _parameter_datatype(component, "updateUserStatus", "suspensionReason")

      Then("login name and suspension reason keep one semantic type across every boundary")
      registerlogin shouldBe "UserAccountLoginName"
      lookuplogin shouldBe "UserAccountLoginName"
      suspensionreason shouldBe "UserAccountSuspensionReason"
    }

    "publish semantic request types and explicit input boundaries" in {
      Given("the generated account operation metadata")
      val component = UserAccountComponent()

      When("authentication request parameters are inspected")
      val expected = Vector(
        ("provisionalRegistration", "identifier", "token", 1, 320),
        ("provisionalRegistration", "password", "password", 1, 1024),
        ("register", "password", "password", 1, 1024),
        ("promoteToFormalRegistration", "proofToken", "token", 1, 8192),
        ("login", "identifier", "token", 1, 320),
        ("login", "password", "password", 1, 1024),
        ("verifyTwoFactorLogin", "challengeId", "token", 1, 255),
        ("verifyTwoFactorLogin", "code", "token", 1, 256),
        ("refreshAccessToken", "refreshToken", "token", 1, 8192),
        ("changePassword", "currentPassword", "password", 1, 1024),
        ("changePassword", "newPassword", "password", 1, 1024),
        ("confirmPasswordReset", "token", "token", 1, 8192),
        ("confirmPasswordReset", "newPassword", "password", 1, 1024),
        ("verifyMyEmail", "proofToken", "token", 1, 8192),
        ("verifyMyPhone", "proofToken", "token", 1, 8192),
        ("createUserAccount", "password", "password", 1, 1024)
      )

      Then("each parameter exposes one datatype and the same Web length contract")
      expected.foreach { case (operationname, parametername, datatype, minlength, maxlength) =>
        val parameter = _parameter(component, operationname, parametername)
        parameter.datatype shouldBe datatype
        parameter.validation.minLength shouldBe Some(minlength)
        parameter.validation.maxLength shouldBe Some(maxlength)
      }
    }

    "enforce semantic request bounds in generated constructors" in {
      Given("valid semantic login credentials")
      val identifier = Token("alice@example.com")
      val password = Password("secret")

      When("the generated login Value is constructed")
      val login = UserLogin(Some(identifier), password)

      Then("the semantic values are retained without primitive String fallback")
      login.identifier.map(_.value) shouldBe Some("alice@example.com")
      login.password.value shouldBe "secret"

      And("the field-specific identifier limit is enforced")
      an[IllegalArgumentException] should be thrownBy
        UserLogin(Some(Token("a" * 321)), password)
    }

    "retain semantic datatypes in automatic entity operation metadata" in {
      Given("the automatic entity search operation generated from the UserAccount entity")

      When("its runtime request metadata is inspected")
      val operation = UserAccountComponent.EntityService.SearchUserAccountOperation
      val parameters = operation.specification.request.parameters.
        map(parameter => parameter.name -> parameter).toMap

      Then("predefined, nominal, and powertype fields keep their canonical datatypes")
      parameters("title").datatype.name shouldBe "I18nTitle"
      parameters("email").datatype.name shouldBe "EmailAddress"
      parameters("loginName").datatype.name shouldBe "UserAccountLoginName"
      parameters("externalSubjectId").datatype.name shouldBe "UserAccountExternalSubjectId"
      parameters("status").datatype.name shouldBe "UserAccountStatus"

      And("the optional search projection retains multiplicity, length, and confidentiality")
      parameters("email").multiplicity shouldBe Multiplicity.ZeroOne
      parameters("email").web.required shouldBe Some(false)
      parameters("email").web.validation shouldBe WebValidationHints(minLength = Some(3), maxLength = Some(254))
      parameters("externalSubjectId").web.validation shouldBe WebValidationHints(minLength = Some(1), maxLength = Some(512))
      parameters("externalSubjectId").confidentiality shouldBe DataConfidentiality.Personal

      And("automatic request construction accepts valid semantic input and rejects invalid input")
      val validrequest = Request.of(
        component = UserAccountComponent.name,
        service = "entity",
        operation = "searchUserAccount",
        properties = List(Property("externalSubjectId", "subject-1", None))
      )
      val invalidrequest = Request.of(
        component = UserAccountComponent.name,
        service = "entity",
        operation = "searchUserAccount",
        properties = List(Property("externalSubjectId", "", None))
      )
      operation.createOperationRequest(validrequest).isSuccess shouldBe true
      operation.createOperationRequest(invalidrequest).isFaillure shouldBe true
    }
  }

  private def _parameter(
    component: UserAccountComponent,
    operationname: String,
    parametername: String
  ) =
    component.operationDefinitions.find(_.name == operationname).flatMap(
      _.parameters.find(_.name == parametername)
    ).getOrElse(fail(s"$operationname.$parametername metadata is missing"))

  private def _parameter_datatype(
    component: UserAccountComponent,
    operationname: String,
    parametername: String
  ): String =
    _parameter(component, operationname, parametername).datatype

  private def _contract(
    name: String,
    kind: String,
    input: String,
    output: String
  ): OperationContract =
    OperationContract(name, kind, input, output, s"${kind}_VALUE")

  private final case class OperationContract(
    name: String,
    kind: String,
    input: String,
    output: String,
    inputvaluekind: String
  )
}
