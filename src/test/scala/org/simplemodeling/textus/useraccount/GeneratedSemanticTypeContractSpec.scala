package org.simplemodeling.textus.useraccount

import java.nio.file.{Files, Path, Paths}

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/*
 * @since   Jul. 16, 2026
 *  version Jul. 21, 2026
 * @version Dec. 17, 2026
 * @author  ASAMI, Tomoharu
 */
final class GeneratedSemanticTypeContractSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "UserAccount generated semantic fields" should {
    "retain classified types across entity forms and operation Values" in {
      Given("the Scala 3.3.8 sources generated from the classified UserAccount CML fields")
      val sources = _generated_sources
      val occurrences = mutable.Map.from(_classified_types.keys.map(_ -> 0))

      When("the primary case class declaration in every generated boundary is inspected")
      sources.foreach { source =>
        val parameters = _primary_case_class_parameters(source)
        _classified_types.foreach { case (fieldname, expectedtypes) =>
          _field_type(parameters, fieldname).foreach { actualtype =>
            withClue(s"${source.toString}: $fieldname has generated type $actualtype: ") {
              expectedtypes.exists(actualtype.contains) shouldBe true
              actualtype should not be "String"
              actualtype should not include "[String]"
            }
            occurrences.update(fieldname, occurrences(fieldname) + 1)
          }
        }
      }

      Then("every classified field is present and none uses primitive String fallback")
      occurrences.foreach { case (fieldname, count) =>
        withClue(s"generated field $fieldname: ") {
          count should be > 0
        }
      }
    }
  }

  private val _classified_types: Map[String, Set[String]] = Map(
    "id" -> Set("EntityId"),
    "nameAttributes" -> Set("NameAttributes"),
    "descriptiveAttributes" -> Set("DescriptiveAttributes"),
    "contentAttributes" -> Set("ContentAttributes"),
    "lifecycleAttributes" -> Set("LifecycleAttributes"),
    "publicationAttributes" -> Set("PublicationAttributes"),
    "securityAttributes" -> Set("SecurityAttributes"),
    "resourceAttributes" -> Set("ResourceAttributes"),
    "auditAttributes" -> Set("AuditAttributes"),
    "mediaAttributes" -> Set("MediaAttributes"),
    "contextualAttribute" -> Set("ContextualAttributes"),
    "name" -> Set("Name"),
    "title" -> Set("I18nTitle"),
    "userAccountId" -> Set("EntityId"),
    "email" -> Set("EmailAddress"),
    "loginName" -> Set("UserAccountLoginName"),
    "phoneNumber" -> Set("PhoneNumber"),
    "locale" -> Set("Locale"),
    "timeZone" -> Set("TimeZone"),
    "suspendedBy" -> Set("UserAccountSuspendedBy"),
    "suspensionReason" -> Set("UserAccountSuspensionReason"),
    "status" -> Set("UserAccountStatus"),
    "emailVerifiedAt" -> Set("Instant"),
    "phoneVerifiedAt" -> Set("Instant"),
    "lastLoginAt" -> Set("Instant"),
    "passwordChangedAt" -> Set("Instant"),
    "suspendedAt" -> Set("Instant"),
    "passwordHash" -> Set("UserAccountPasswordHash"),
    "refreshSessionId" -> Set("UserAccountSessionReference"),
    "successorSessionId" -> Set("UserAccountSessionReference"),
    "tokenHash" -> Set("UserAccountTokenHash"),
    "issuedAt" -> Set("Instant"),
    "expiresAt" -> Set("Instant"),
    "revokedAt" -> Set("Instant"),
    "lastAccessedAt" -> Set("Instant"),
    "rotatedAt" -> Set("Instant"),
    "clientId" -> Set("UserAccountClientId"),
    "deviceInfo" -> Set("UserAccountDeviceInfo"),
    "ipAddress" -> Set("IpAddress"),
    "userAgent" -> Set("UserAccountUserAgent"),
    "identifier" -> Set("Token"),
    "password" -> Set("Password"),
    "proofToken" -> Set("Token"),
    "challengeId" -> Set("Token"),
    "code" -> Set("Token"),
    "refreshToken" -> Set("Token"),
    "currentPassword" -> Set("Password"),
    "newPassword" -> Set("Password"),
    "identityPresentation" -> Set("IdentityPresentation"),
    "personalProfile" -> Set("PersonalProfile"),
    "organizationSupport" -> Set("OrganizationSupport"),
    "offset" -> Set("Int"),
    "limit" -> Set("Int")
  )

  private def _generated_sources: Vector[Path] = {
    val packagepath = Paths.get(
      "target",
      "scala-3.3.8",
      "src_managed",
      "main",
      "scala",
      "org",
      "simplemodeling",
      "textus",
      "useraccount"
    )
    val roots = Vector(
      packagepath.resolve("entity/create"),
      packagepath.resolve("entity/read"),
      packagepath.resolve("entity/query"),
      packagepath.resolve("entity/update"),
      packagepath.resolve("value")
    )

    roots.flatMap { root =>
      val sources = _scala_sources(root)
      withClue(s"generated Scala sources under $root: ") {
        sources should not be empty
      }
      sources
    }
  }

  private def _scala_sources(directory: Path): Vector[Path] = {
    Files.isDirectory(directory) shouldBe true
    val stream = Files.walk(directory)
    try {
      stream.iterator.asScala
        .filter(path => Files.isRegularFile(path) && path.toString.endsWith(".scala"))
        .toVector
    } finally {
      stream.close()
    }
  }

  private def _primary_case_class_parameters(source: Path): String = {
    val text = Files.readString(source)
    val declarationstart = text.indexOf("case class ")
    if (declarationstart < 0)
      ""
    else {
      val parameterstart = text.indexOf('(', declarationstart)
      require(parameterstart >= 0, s"case class parameters are missing: $source")
      val parameterend = _matching_parenthesis(text, parameterstart)
      text.substring(parameterstart + 1, parameterend)
    }
  }

  private def _matching_parenthesis(text: String, start: Int): Int = {
    var depth = 0
    var index = start
    while (index < text.length) {
      text.charAt(index) match {
        case '(' => depth += 1
        case ')' =>
          depth -= 1
          if (depth == 0)
            return index
        case _ =>
      }
      index += 1
    }
    fail(s"unterminated generated case class declaration at offset $start")
  }

  private def _field_type(parameters: String, fieldname: String): Option[String] = {
    val marker = s"$fieldname: "
    val fieldstart = parameters.indexOf(marker)
    if (fieldstart < 0)
      None
    else {
      val typestart = fieldstart + marker.length
      var squaredepth = 0
      var rounddepth = 0
      var index = typestart
      while (index < parameters.length && !(parameters.charAt(index) == ',' && squaredepth == 0 && rounddepth == 0)) {
        parameters.charAt(index) match {
          case '[' => squaredepth += 1
          case ']' => squaredepth -= 1
          case '(' => rounddepth += 1
          case ')' => rounddepth -= 1
          case _ =>
        }
        index += 1
      }
      Some(parameters.substring(typestart, index).trim)
    }
  }
}
