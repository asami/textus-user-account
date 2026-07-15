package org.simplemodeling.textus.useraccount

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

final class UserAccountWebDescriptorSpec extends AnyWordSpec with Matchers {
  "User account Web descriptor" should {
    "declare authentication pages as screen-mode pages" in {
      val webYaml = Files.readString(
        Paths.get("src/main/car/web/web.yaml"),
        StandardCharsets.UTF_8
      )

      Vector(
        "signin",
        "signup",
        "password-reset",
        "password-reset-sent",
        "password-reset-confirm",
        "password-reset-success",
        "two-factor",
        "two-factor-challenge",
        "account"
      ).foreach { page =>
        webYaml should include (s"  ${page}:\n    mode: screen")
      }
    }

    "publish a protected component-owned account and session page" in {
      val webyaml = Files.readString(
        Paths.get("src/main/car/web/web.yaml"),
        StandardCharsets.UTF_8
      )
      val account = Files.readString(
        Paths.get("src/main/web/account/index.html"),
        StandardCharsets.UTF_8
      )

      webyaml should include ("user-account.user.get-my-account: protected")
      webyaml should include ("path: /web/textus-user-account/account")
      account should include ("""component="user-account"""")
      account should include ("""operation="get-my-account"""")
      account should include ("""action="/web/textus-user-account/logout"""")
    }

    "apply one component-owned locale asset to every account page" in {
      val webyaml = Files.readString(
        Paths.get("src/main/car/web/web.yaml"),
        StandardCharsets.UTF_8
      )
      val i18n = Files.readString(
        Paths.get("src/main/web/assets/account-i18n.js"),
        StandardCharsets.UTF_8
      )

      webyaml should include ("/web/textus-user-account/signin/assets/account-i18n.js")
      i18n should include ("const storageKey = \"textus.locale\"")
      i18n should include ("new URLSearchParams(global.location.search).get(\"lang\")")
      i18n should include ("Unable to reach the account service")
      i18n should include ("data-textus-locale-switch")
    }

    "read debug-wrapped form API session responses on sign-in pages" in {
      val signin = Files.readString(
        Paths.get("src/main/web/signin/index.html"),
        StandardCharsets.UTF_8
      )
      val challenge = Files.readString(
        Paths.get("src/main/web/two-factor-challenge/index.html"),
        StandardCharsets.UTF_8
      )

      signin should include ("function responseDataOf(payload)")
      signin should include ("payload.data")
      signin should include ("function accessSessionIdOf(payload)")
      signin should include ("function twoFactorRequiredOf(payload)")
      signin should include ("twoFactorRequiredOf(payload)")
      signin should include ("""<textus:hidden-context keys="pageContext.session.cookieName"></textus:hidden-context>""")
      signin should include ("""document.querySelector('[name="pageContext.session.cookieName"]')""")
      challenge should include ("function responseDataOf(payload)")
      challenge should include ("payload.data")
      challenge should include ("function accessSessionIdOf(payload)")
      challenge should include ("""<textus:hidden-context keys="pageContext.session.cookieName"></textus:hidden-context>""")
    }

    "show field-level signup validation messages" in {
      val signup = Files.readString(
        Paths.get("src/main/web/signup/index.html"),
        StandardCharsets.UTF_8
      )

      signup should include ("<form id=\"signup-form\" novalidate>")
      signup should include ("function showFieldError(field)")
      signup should include ("className = \"invalid-feedback\"")
      signup should include ("field.classList.add(\"is-invalid\")")
      signup should include ("Review the highlighted fields and try again.")
      signup should include ("field.addEventListener(\"invalid\"")
    }
  }
}
