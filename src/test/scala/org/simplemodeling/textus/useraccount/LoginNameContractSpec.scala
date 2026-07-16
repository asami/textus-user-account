package org.simplemodeling.textus.useraccount

import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.useraccount.datatype.UserAccountLoginName

/*
 * @since   Jul. 16, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class LoginNameContractSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "UserAccountLoginName" should {
    "preserve an exact case-sensitive account identity" in {
      Given("two login names that differ only by case")
      val lowercase = "alice"
      val titlecase = "Alice"

      When("the generated nominal scalar constructs both names")
      val lower = UserAccountLoginName(lowercase)
      val title = UserAccountLoginName.createC(Record.dataAuto("value" -> titlecase)).TAKE

      Then("both values retain their authored identity without normalization")
      lower.value shouldBe lowercase
      title.value shouldBe titlecase
      lower should not be title
      title.toDataStore() shouldBe titlecase
    }

    "enforce one length contract in registration and lookup metadata" in {
      Given("the generated login-name scalar and both public operation parameters")
      val registerparameter = UserAccountComponent.UserService.RegisterOperation.
        specification.request.parameters.find(_.name == "loginName").getOrElse(
          fail("register loginName parameter is missing")
        )
      val lookupparameter = UserAccountComponent.UserService.LookupUserByLoginNameOperation.
        specification.request.parameters.find(_.name == "loginName").getOrElse(
          fail("lookupUserByLoginName loginName parameter is missing")
        )

      When("boundary and out-of-bound values are constructed")
      val minimum = UserAccountLoginName("x")
      val maximum = UserAccountLoginName("x" * 255)

      Then("the scalar accepts both declared boundaries")
      minimum.value.length shouldBe 1
      maximum.value.length shouldBe 255

      And("the scalar rejects empty and overlong values")
      an[IllegalArgumentException] should be thrownBy UserAccountLoginName("")
      an[IllegalArgumentException] should be thrownBy UserAccountLoginName("x" * 256)
      UserAccountLoginName.createC("").isFaillure shouldBe true
      UserAccountLoginName.createC("x" * 256).isFaillure shouldBe true

      And("registration and lookup expose the same nominal range")
      Vector(registerparameter, lookupparameter).foreach { parameter =>
        parameter.datatype.name shouldBe "useraccountloginname"
        parameter.web.validation.minLength shouldBe Some(1)
        parameter.web.validation.maxLength shouldBe Some(255)
      }
    }
  }
}
