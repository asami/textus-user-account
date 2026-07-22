/*
 * @since   Jul. 22, 2026
 * @version Jul. 22, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.useraccount

import java.time.Instant

import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.security.AuthenticationRequest

/**
 * The stable result of provider-specific assertion verification.
 *
 * Provider adapters must remove raw assertions, credentials, and provider
 * tokens before constructing this value.  It is the only external-identity
 * input accepted by the account-session resolution API.
 */
final case class VerifiedFederatedIdentity private (
  provider: String,
  externalSubject: String,
  authenticatedAt: Instant
)

object VerifiedFederatedIdentity:
  def create(
    provider: String,
    externalSubject: String,
    authenticatedAt: Instant = Instant.now
  ): Consequence[VerifiedFederatedIdentity] =
    for
      p <- _required("provider", provider, 255)
      s <- _required_opaque_subject(externalSubject)
    yield
      VerifiedFederatedIdentity(p, s, authenticatedAt)

  private def _required(
    label: String,
    value: String,
    maximumLength: Int
  ): Consequence[String] =
    val normalized = Option(value).map(_.trim).getOrElse("")
    if (normalized.isEmpty)
      Consequence.argumentMissingInput(label)
    else if (normalized.length > maximumLength)
      Consequence.argumentInvalid(s"$label must be at most $maximumLength characters")
    else
      Consequence.success(normalized)

  private def _required_opaque_subject(
    value: String
  ): Consequence[String] =
    val subject = Option(value).getOrElse("")
    if (subject.trim.isEmpty)
      Consequence.argumentMissingInput("external subject")
    else if (subject.length > 512)
      Consequence.argumentInvalid("external subject must be at most 512 characters")
    else
      Consequence.success(subject)

/**
 * Provider-specific verification boundary.  Profile-based adapter selection is
 * deliberately outside this contract and is introduced by FL-04.
 */
trait FederatedAuthenticationAdapter:
  def provider: String

  def authenticate(
    request: AuthenticationRequest
  )(using ExecutionContext): Consequence[VerifiedFederatedIdentity]
