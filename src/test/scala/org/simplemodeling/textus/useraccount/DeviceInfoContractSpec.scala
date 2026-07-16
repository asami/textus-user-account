package org.simplemodeling.textus.useraccount

import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.useraccount.datatype.UserAccountDeviceInfo

/*
 * @since   Jul. 16, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class DeviceInfoContractSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "UserAccountDeviceInfo" should {
    "preserve one opaque technical descriptor without inventing structured fields" in {
      Given("a component-supplied device descriptor with provider-specific syntax")
      val source = "managed-device profile / kiosk #42"

      When("the generated nominal scalar crosses Record and datastore boundaries")
      val value = UserAccountDeviceInfo.createC(Record.dataAuto("value" -> source)).TAKE

      Then("the authored descriptor remains one exact nonlocalized value")
      value.value shouldBe source
      value.toDataStore() shouldBe source
      value.toRecord().getString("value") shouldBe Some(source)
    }

    "enforce one bounded technical-text contract in session metadata" in {
      Given("the generated device-info scalar and automatic access-session search parameter")
      val parameter = UserAccountComponent.EntityService.SearchAccessSessionOperation.
        specification.request.parameters.find(_.name == "deviceInfo").getOrElse(
          fail("searchAccessSession deviceInfo parameter is missing")
        )

      When("boundary and out-of-bound values are constructed")
      val minimum = UserAccountDeviceInfo("x")
      val maximum = UserAccountDeviceInfo("x" * 4096)

      Then("the scalar accepts both declared boundaries")
      minimum.value.length shouldBe 1
      maximum.value.length shouldBe 4096

      And("the scalar rejects empty and overlong descriptors")
      an[IllegalArgumentException] should be thrownBy UserAccountDeviceInfo("")
      an[IllegalArgumentException] should be thrownBy UserAccountDeviceInfo("x" * 4097)
      UserAccountDeviceInfo.createC("").isFaillure shouldBe true
      UserAccountDeviceInfo.createC("x" * 4097).isFaillure shouldBe true

      And("session metadata exposes the same nominal range")
      parameter.datatype.name shouldBe "UserAccountDeviceInfo"
      parameter.web.validation.minLength shouldBe Some(1)
      parameter.web.validation.maxLength shouldBe Some(4096)
    }
  }
}
