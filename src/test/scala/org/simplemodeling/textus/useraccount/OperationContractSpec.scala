package org.simplemodeling.textus.useraccount

import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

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
  }

  private def _parameter_datatype(
    component: UserAccountComponent,
    operationname: String,
    parametername: String
  ): String =
    component.operationDefinitions.find(_.name == operationname).flatMap(
      _.parameters.find(_.name == parametername)
    ).map(_.datatype).getOrElse(
      fail(s"$operationname.$parametername metadata is missing")
    )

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
