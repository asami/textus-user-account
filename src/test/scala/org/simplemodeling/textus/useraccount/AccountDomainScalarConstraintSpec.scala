package org.simplemodeling.textus.useraccount

import org.goldenport.Consequence
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.useraccount.datatype.*

/*
 * @since   Jul. 16, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class AccountDomainScalarConstraintSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "Persisted account domain scalars" should {
    "accept values within their authored CML length contracts" in {
      Given("opaque identity, audit, secret hash, session, client, and user-agent values")

      When("the generated nominal scalar constructors validate them")
      val externalsubjectid = UserAccountExternalSubjectId("issuer:subject-42")
      val suspendedby = UserAccountSuspendedBy("account-7")
      val suspensionreason = UserAccountSuspensionReason("Policy review required.")
      val passwordhash = UserAccountPasswordHash("argon2id:password-digest")
      val sessionreference = UserAccountSessionReference("session-42")
      val tokenhash = UserAccountTokenHash("sha256:token-digest")
      val clientid = UserAccountClientId("account-web")
      val useragent = UserAccountUserAgent("ExampleBrowser/1.0")

      Then("the generated types preserve each accepted value")
      externalsubjectid.value shouldBe "issuer:subject-42"
      suspendedby.value shouldBe "account-7"
      suspensionreason.value shouldBe "Policy review required."
      passwordhash.value shouldBe "argon2id:password-digest"
      sessionreference.value shouldBe "session-42"
      tokenhash.value shouldBe "sha256:token-digest"
      clientid.value shouldBe "account-web"
      useragent.value shouldBe "ExampleBrowser/1.0"
    }

    "reject empty and oversized values at generated boundaries" in {
      Given("values outside every authored account scalar length boundary")

      When("direct construction and Record decoding validate the same CML constraints")
      val failures = Vector(
        "empty external subject id" -> UserAccountExternalSubjectId.createC(""),
        "oversized external subject id through Record" ->
          UserAccountExternalSubjectId.createC(Record.dataAuto("value" -> "e" * 513)),
        "empty suspended-by actor" -> UserAccountSuspendedBy.createC(""),
        "oversized suspended-by actor" -> UserAccountSuspendedBy.createC("a" * 256),
        "empty suspension reason" -> UserAccountSuspensionReason.createC(""),
        "oversized suspension reason" -> UserAccountSuspensionReason.createC("r" * 4097),
        "empty password hash" -> UserAccountPasswordHash.createC(""),
        "oversized password hash" -> UserAccountPasswordHash.createC("h" * 1025),
        "empty session reference" -> UserAccountSessionReference.createC(""),
        "oversized session reference" -> UserAccountSessionReference.createC("s" * 256),
        "empty token hash" -> UserAccountTokenHash.createC(""),
        "oversized token hash" -> UserAccountTokenHash.createC("t" * 1025),
        "empty client id" -> UserAccountClientId.createC(""),
        "oversized client id" -> UserAccountClientId.createC("c" * 256),
        "empty user agent" -> UserAccountUserAgent.createC(""),
        "oversized user agent" -> UserAccountUserAgent.createC("u" * 4097)
      )

      Then("each generated boundary returns a deterministic validation failure")
      failures.foreach { case (clue, result) =>
        withClue(s"$clue: ") {
          result shouldBe a[Consequence.Failure[?]]
        }
      }
    }
  }
}
