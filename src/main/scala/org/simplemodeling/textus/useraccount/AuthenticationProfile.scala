/*
 * @since   Jul. 22, 2026
 * @version Jul. 22, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.useraccount

import org.goldenport.Consequence
import org.goldenport.cncf.config.{ComponentInitializationParameters, ComponentParameterKey}

/**
 * Deployment-selected human-authentication methods for this component.
 *
 * Component initialization parameters inherit runtime defaults and allow a
 * component-instance descriptor to override them.  Provider identifiers are
 * compared case-insensitively, while verified external subjects stay opaque.
 */
final case class AuthenticationProfile(
  localPasswordEnabled: Boolean = true,
  federationEnabled: Boolean = false,
  federatedProviders: Set[String] = Set.empty,
  customProvidersEnabled: Boolean = false
):
  def permitsFederatedProvider(provider: String): Boolean =
    federationEnabled && {
      val normalized = AuthenticationProfile.normalizeProvider(provider)
      customProvidersEnabled || federatedProviders.contains(normalized)
    }

object AuthenticationProfile:
  val localPasswordEnabledKey: ComponentParameterKey[Boolean] =
    ComponentParameterKey.optionalBoolean("textus.user-account.auth.local-password.enabled")
  val federationEnabledKey: ComponentParameterKey[Boolean] =
    ComponentParameterKey.optionalBoolean("textus.user-account.auth.federation.enabled")
  val federatedProvidersKey: ComponentParameterKey[String] =
    ComponentParameterKey.optionalString("textus.user-account.auth.federation.providers")
  val customProvidersEnabledKey: ComponentParameterKey[Boolean] =
    ComponentParameterKey.optionalBoolean("textus.user-account.auth.federation.custom-providers.enabled")

  val parameterDeclarations: Vector[ComponentParameterKey[?]] = Vector(
    localPasswordEnabledKey,
    federationEnabledKey,
    federatedProvidersKey,
    customProvidersEnabledKey
  )

  def resolve(
    parameters: ComponentInitializationParameters
  ): Consequence[AuthenticationProfile] =
    for
      local <- _value(parameters, localPasswordEnabledKey, true)
      federation <- _value(parameters, federationEnabledKey, false)
      providers <- _value(parameters, federatedProvidersKey, "")
      custom <- _value(parameters, customProvidersEnabledKey, false)
    yield
      AuthenticationProfile(
        localPasswordEnabled = local,
        federationEnabled = federation,
        federatedProviders = providers.split(",").iterator.map(normalizeProvider).filter(_.nonEmpty).toSet,
        customProvidersEnabled = custom
      )

  def normalizeProvider(value: String): String =
    Option(value).map(_.trim.toLowerCase(java.util.Locale.ROOT)).getOrElse("")

  private def _value[A](
    parameters: ComponentInitializationParameters,
    key: ComponentParameterKey[A],
    default: A
  ): Consequence[A] =
    parameters.resolve(key).map(_.value.getOrElse(default))
