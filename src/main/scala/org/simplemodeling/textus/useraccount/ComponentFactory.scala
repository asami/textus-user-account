package org.simplemodeling.textus.useraccount

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.{Locale, TimeZone}
import scala.collection.concurrent.TrieMap

import cats.syntax.all.*
import org.goldenport.Consequence
import org.goldenport.datatype.{EmailAddress, I18nTitle, IpAddress, Name, PhoneNumber}
import org.simplemodeling.model.datatype.{EntityCollectionId, EntityId}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.protocol.operation.OperationResponse.RecordResponse
import org.goldenport.record.Record
import org.goldenport.protocol.{Property, Request}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentInit, EntityRuntimePlanProvider}
import org.goldenport.cncf.config.{ComponentInitializationParameters, ComponentParameterKey, OperationMode, RuntimeConfig}
import org.goldenport.cncf.CncfVersion
import org.goldenport.cncf.context.{Capability, ExecutionContext, Principal, PrincipalId, SecurityContext, SecurityLevel, SessionContext, SubjectKind}
import org.goldenport.cncf.datastore.{ComponentDataStore, Query as DsQuery, QueryDirective as DsQueryDirective}
import org.goldenport.cncf.directive.Query
import org.goldenport.cncf.entity.{EntityQuery, EntityStore}
import org.goldenport.cncf.entity.runtime.{EntityMemoryPolicy, EntityRuntimePlan, PartitionStrategy, WorkingSetDefinition}
import org.goldenport.cncf.operation.CmlOperationAccess
import org.goldenport.cncf.messagedelivery.{DeliveryChannel, UnifiedMessage, MessageDeliveryProviderRuntime}
import org.goldenport.cncf.security.{AuthenticationProvider, AuthenticationRequest, AuthenticationResult, OperationAccessPolicy, PublicPrincipalId, SecuritySubject, SessionId}
import org.goldenport.cncf.unitofwork.{ExecUowM, UnitOfWorkAuthorization}
import org.simplemodeling.model.directive.{Condition, Update}
import org.simplemodeling.model.statemachine.ActivationStatus
import org.simplemodeling.model.value.{ResourceAttributes, ResourceAttributesUpdate}

import org.simplemodeling.textus.useraccount.datatype.{UserAccountClientId, UserAccountDeviceInfo, UserAccountExternalSubjectId, UserAccountFederationProvider, UserAccountLoginName, UserAccountPasswordHash, UserAccountSessionReference, UserAccountSuspendedBy, UserAccountSuspensionReason, UserAccountTokenHash, UserAccountUserAgent}
import org.simplemodeling.textus.useraccount.entity.{AccessSession => AccessSessionEntity, Credential => CredentialEntity, FederatedIdentity => FederatedIdentityEntity, RefreshSession => RefreshSessionEntity, UserAccount => UserAccountEntity, UserProfile => UserProfileEntity}
import org.simplemodeling.textus.useraccount.entity.create.{AccessSession => AccessSessionCreate, Credential => CredentialCreate, FederatedIdentity => FederatedIdentityCreate, RefreshSession => RefreshSessionCreate, UserAccount => UserAccountCreate}
import org.simplemodeling.textus.useraccount.entity.query.{AccessSession => AccessSessionQuery, Credential => CredentialQuery, FederatedIdentity => FederatedIdentityQuery, RefreshSession => RefreshSessionQuery, UserAccount => UserAccountQuery, UserProfile => UserProfileQuery}
import org.simplemodeling.textus.useraccount.entity.update.{AccessSession => AccessSessionUpdate, Credential => CredentialUpdate, RefreshSession => RefreshSessionUpdate, UserAccount => UserAccountUpdate}

/*
 * @since   Mar. 23, 2026
 *  version Mar. 24, 2026
 *  version Apr. 25, 2026
 *  version May.  9, 2026
 *  version Jun. 18, 2026
 *  version Jul. 22, 2026
 * @version Aug.  8, 2026
 * @author  ASAMI, Tomoharu
 */
class ComponentFactory extends UserAccountComponent.Factory with EntityRuntimePlanProvider:
  import UserAccountComponent.AggregateService
  import UserAccountComponent.ManagementService
  import UserAccountComponent.UserService

  override def authorizeOperationAccess(
    action: org.goldenport.cncf.action.Action,
    access: CmlOperationAccess,
    core: ActionCall.Core
  ): Option[Consequence[Unit]] =
    access.policy.trim.toLowerCase(java.util.Locale.ROOT) match
      case "owner_or_manager" | "owner-or-manager" =>
        Some(ComponentFactory.authorizeOwnerOrManagerUserAccount(action.request.toRecord, access)(using core.executionContext))
      case "manager_only" | "manager-only" =>
        Some(OperationAccessPolicy.authorizeManagerOnly()(using core.executionContext))
      case _ => None

  override def authorizeOperationEntity(
    action: org.goldenport.cncf.action.Action,
    entityName: String,
    core: ActionCall.Core
  ): Option[Consequence[Unit]] =
    entityName.trim.toLowerCase(java.util.Locale.ROOT) match
      case "useraccount" | "user_account" =>
        Some(ComponentFactory.authorizeUserAccountEntityOperation(action.name, action.request.toRecord, entityName)(using core.executionContext))
      case _ => None

  override def authorizeUnitOfWork(
    authorization: UnitOfWorkAuthorization,
    uow: org.goldenport.cncf.unitofwork.UnitOfWork
  ): Option[Consequence[Unit]] =
    None

  override def initializationParameterDeclarations: Vector[ComponentParameterKey[?]] =
    AuthenticationProfile.parameterDeclarations ++ ComponentFactory._debug_auth_parameter_declarations

  /** Override in a component-specific factory to register verified adapters. */
  def federatedAuthenticationAdapters: Vector[FederatedAuthenticationAdapter] =
    Vector.empty

  override val aggregate: UserAccountComponent.AggregateServiceFactory =
    new UserAccountAggregateServiceFactory

  private final class UserAccountAggregateServiceFactory extends UserAccountComponent.AggregateServiceFactory:
    import AggregateService.*

    override def createLoadUserAccountActionCall(
      core: ActionCall.Core,
      action: LoadUserAccountQuery
    ): LoadUserAccountActionCall =
      LoadUserAccountAggregateActionCallImpl(core, action)

  private final case class LoadUserAccountAggregateActionCallImpl(
    core: ActionCall.Core,
    override val action: AggregateService.LoadUserAccountQuery
  ) extends AggregateService.LoadUserAccountActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      val internalctx = ExecutionContext.withAggregateInternalRead(executionContext, true)
      val memberquery = Query(Record.data("userAccountId" -> action.id.value))
      for
        account <- exec_from(
          EntityStore
            .standard()
            .load[UserAccountEntity](action.id)(using summon, internalctx)
            .flatMap(x => Consequence.successOrEntityNotFound(x)(action.id))
        )
        profiles <- exec_from(
          EntityStore
            .standard()
            .search[UserProfileEntity](EntityQuery(UserProfileEntity.collectionId, memberquery))(using summon, internalctx)
        )
        credentials <- exec_from(
          EntityStore
            .standard()
            .search[CredentialEntity](EntityQuery(CredentialEntity.collectionId, memberquery))(using summon, internalctx)
        )
        federatedidentities <- exec_from(
          EntityStore
            .standard()
            .search[FederatedIdentityEntity](EntityQuery(FederatedIdentityEntity.collectionId, memberquery))(using summon, internalctx)
        )
        accesssessions <- exec_from(
          EntityStore
            .standard()
            .search[AccessSessionEntity](EntityQuery(AccessSessionEntity.collectionId, memberquery))(using summon, internalctx)
        )
        refreshsessions <- exec_from(
          EntityStore
            .standard()
            .search[RefreshSessionEntity](EntityQuery(RefreshSessionEntity.collectionId, memberquery))(using summon, internalctx)
        )
      yield
        OperationResponse.RecordResponse(
          account.toRecord() ++ Record.dataAuto(
            "userProfile" -> profiles.data.map(_.toRecord()),
            "credential" -> credentials.data.map(_.toRecord()),
            "federatedIdentity" -> federatedidentities.data.map(_.toRecord()),
            "accessSession" -> accesssessions.data.map(_.toRecord()),
            "refreshSession" -> refreshsessions.data.map(_.toRecord())
          )
        )

  override protected def create_Component(params: ComponentCreate): Component =
    new UserAccountComponent() {
      private val _debug_auth_working_set = new ComponentFactory.DebugAuthWorkingSet()
      private var _authentication_profile = AuthenticationProfile()

      override def displayName: String = "Textus User Account"

      override protected def initialize_Component(params: ComponentInit): Unit =
        _authentication_profile = AuthenticationProfile.resolve(params.initializationParameters).TAKE
        ComponentFactory._bootstrap_debug_auth(params.initializationParameters, _debug_auth_working_set) match
          case Consequence.Success(_) => ()
          case m: Consequence.Failure[?] =>
            throw new IllegalArgumentException(m.conclusion.show)

      override def authenticationProviders: Vector[AuthenticationProvider] =
        Vector(ComponentFactory._user_account_authentication_provider(
          this,
          _debug_auth_working_set,
          _authentication_profile,
          ComponentFactory.this.federatedAuthenticationAdapters
        ))
    }

  override val view = new UserAccountComponent.ViewServiceFactory() {
    override def createLoadUserProfileActionCall(
      core: ActionCall.Core,
      action: UserAccountComponent.ViewService.LoadUserProfileQuery
    ): UserAccountComponent.ViewService.LoadUserProfileActionCall =
      LoadUserProfileViewActionCallImpl(core, action)
  }

  override val entityRuntimePlans: Vector[EntityRuntimePlan[Any]] =
    Vector(
      EntityRuntimePlan(
        entityName = UserAccountQuery.collectionId.name,
        memoryPolicy = EntityMemoryPolicy.LoadToMemory,
        workingSet = Some(
          WorkingSetDefinition(
            entityName = UserAccountQuery.collectionId.name,
            entities = ComponentFactory.LoginWorkingSet.snapshot
          )
        ),
        partitionStrategy = PartitionStrategy.byOrganizationMonthUTC,
        maxPartitions = 64,
        maxEntitiesPerPartition = 10000
      ),
      EntityRuntimePlan(
        entityName = CredentialQuery.collectionId.name,
        memoryPolicy = EntityMemoryPolicy.StoreOnly,
        workingSet = None,
        partitionStrategy = PartitionStrategy.byOrganizationMonthUTC,
        maxPartitions = 64,
        maxEntitiesPerPartition = 10000
      ),
      EntityRuntimePlan(
        entityName = FederatedIdentityQuery.collectionId.name,
        memoryPolicy = EntityMemoryPolicy.StoreOnly,
        workingSet = None,
        partitionStrategy = PartitionStrategy.byOrganizationMonthUTC,
        maxPartitions = 64,
        maxEntitiesPerPartition = 10000
      ),
      EntityRuntimePlan(
        entityName = AccessSessionQuery.collectionId.name,
        memoryPolicy = EntityMemoryPolicy.StoreOnly,
        workingSet = None,
        partitionStrategy = PartitionStrategy.byOrganizationMonthUTC,
        maxPartitions = 64,
        maxEntitiesPerPartition = 10000
      ),
      EntityRuntimePlan(
        entityName = RefreshSessionQuery.collectionId.name,
        memoryPolicy = EntityMemoryPolicy.StoreOnly,
        workingSet = None,
        partitionStrategy = PartitionStrategy.byOrganizationMonthUTC,
        maxPartitions = 64,
        maxEntitiesPerPartition = 10000
      ),
      EntityRuntimePlan(
        entityName = UserProfileQuery.collectionId.name,
        memoryPolicy = EntityMemoryPolicy.StoreOnly,
        workingSet = None,
        partitionStrategy = PartitionStrategy.byOrganizationMonthUTC,
        maxPartitions = 64,
        maxEntitiesPerPartition = 10000
      )
    )

  override val User: UserAccountComponent.UserServiceFactory = new UserAccountComponent.UserServiceFactory:
    override def createProvisionalRegistrationActionCall(
      core: ActionCall.Core,
      action: UserService.UserProvisionalRegistration
    ): UserService.ProvisionalRegistrationActionCall =
      ProvisionalRegistrationActionCallImpl(core, action)

    override def createRegisterActionCall(
      core: ActionCall.Core,
      action: UserService.UserRegister
    ): UserService.RegisterActionCall =
      RegisterActionCallImpl(core, action)

    override def createPromoteToFormalRegistrationActionCall(
      core: ActionCall.Core,
      action: UserService.UserPromoteToFormalRegistration
    ): UserService.PromoteToFormalRegistrationActionCall =
      PromoteToFormalRegistrationActionCallImpl(core, action)

    override def createLoginActionCall(
      core: ActionCall.Core,
      action: UserService.UserLogin
    ): UserService.LoginActionCall =
      LoginActionCallImpl(core, action)

    override def createLogoutActionCall(
      core: ActionCall.Core,
      action: UserService.UserLogout
    ): UserService.LogoutActionCall =
      LogoutActionCallImpl(core, action)

    override def createLogoutAllActionCall(
      core: ActionCall.Core,
      action: UserService.UserLogoutAll
    ): UserService.LogoutAllActionCall =
      LogoutAllActionCallImpl(core, action)

    override def createRefreshAccessTokenActionCall(
      core: ActionCall.Core,
      action: UserService.UserRefreshAccessToken
    ): UserService.RefreshAccessTokenActionCall =
      RefreshAccessTokenActionCallImpl(core, action)

    override def createChangePasswordActionCall(
      core: ActionCall.Core,
      action: UserService.UserChangePassword
    ): UserService.ChangePasswordActionCall =
      ChangePasswordActionCallImpl(core, action)

    override def createVerifyMyEmailActionCall(
      core: ActionCall.Core,
      action: UserService.UserVerifyMyEmail
    ): UserService.VerifyMyEmailActionCall =
      VerifyMyEmailActionCallImpl(core, action)

    override def createVerifyMyPhoneActionCall(
      core: ActionCall.Core,
      action: UserService.UserVerifyMyPhone
    ): UserService.VerifyMyPhoneActionCall =
      VerifyMyPhoneActionCallImpl(core, action)

    override def createRequestPasswordResetActionCall(
      core: ActionCall.Core,
      action: UserService.UserRequestPasswordReset
    ): UserService.RequestPasswordResetActionCall =
      RequestPasswordResetActionCallImpl(core, action)

    override def createConfirmPasswordResetActionCall(
      core: ActionCall.Core,
      action: UserService.UserConfirmPasswordReset
    ): UserService.ConfirmPasswordResetActionCall =
      ConfirmPasswordResetActionCallImpl(core, action)

    override def createEnrollTwoFactorActionCall(
      core: ActionCall.Core,
      action: UserService.UserEnrollTwoFactor
    ): UserService.EnrollTwoFactorActionCall =
      EnrollTwoFactorActionCallImpl(core, action)

    override def createVerifyTwoFactorLoginActionCall(
      core: ActionCall.Core,
      action: UserService.UserVerifyTwoFactorLogin
    ): UserService.VerifyTwoFactorLoginActionCall =
      VerifyTwoFactorLoginActionCallImpl(core, action)

    override def createGetMyAccountActionCall(
      core: ActionCall.Core,
      action: UserService.UserGetMyAccount
    ): UserService.GetMyAccountActionCall =
      GetMyAccountActionCallImpl(core, action)

    override def createLookupUserByLoginNameActionCall(
      core: ActionCall.Core,
      action: UserService.UserLookupByLoginName
    ): UserService.LookupUserByLoginNameActionCall =
      LookupUserByLoginNameActionCallImpl(core, action)

  override val Management: UserAccountComponent.ManagementServiceFactory = new UserAccountComponent.ManagementServiceFactory:
    override def createCreateUserAccountActionCall(
      core: ActionCall.Core,
      action: ManagementService.AdminCreateUserAccount
    ): ManagementService.CreateUserAccountActionCall =
      ManagementCreateUserAccountActionCallImpl(core, action)

    override def createUpdateUserStatusActionCall(
      core: ActionCall.Core,
      action: ManagementService.AdminUpdateUserStatus
    ): ManagementService.UpdateUserStatusActionCall =
      ManagementUpdateUserStatusActionCallImpl(core, action)

    override def createDeleteUserAccountActionCall(
      core: ActionCall.Core,
      action: ManagementService.AdminDeleteUserAccount
    ): ManagementService.DeleteUserAccountActionCall =
      ManagementDeleteUserAccountActionCallImpl(core, action)

    override def createListUserAccountsActionCall(
      core: ActionCall.Core,
      action: ManagementService.AdminListUserAccounts
    ): ManagementService.ListUserAccountsActionCall =
      ManagementListUserAccountsActionCallImpl(core, action)

  private trait UserAccountActionSupport:
    self: org.goldenport.cncf.action.ActionCall =>

    protected final def create_user_and_credential(
      record: Record,
      defaultStatus: Option[String]
    ): ExecUowM[OperationResponse] =
      val normalizedrecord = ComponentFactory.normalizeDataStoreRecord(record)
      for
        password <- exec_from(required_string(normalizedrecord, List("password")))
        userrecord0 <- exec_from(_with_registration_email(normalizedrecord))
        userrecord = _with_default_status(userrecord0, defaultStatus)
        email <- exec_from(required_string(userrecord, List("email")))
        _ <- _require_email_available(email)
        loginname <- exec_from(required_string(userrecord, List("loginName")))
        _ <- _require_login_name_available(loginname)
        status <- exec_from(_required_status(userrecord))
        _ <- exec_from(ComponentFactory.requireCreatableStatus(status))
        user0 <- exec_from(UserAccountCreate.createWithExecutionContextC(userrecord)(using executionContext))
        user = user0.withResourceAttributes(ResourceAttributes(activationStatus = ComponentFactory.activationStatusForUserAccountStatus(status)))
        created <- entity_create(user)
        credentialrecord = Record.dataAuto(
          "userAccountId" -> created.id,
          "passwordHash" -> _password_hash(password)
        )
        credential0 <- exec_from(CredentialCreate.createWithExecutionContextC(credentialrecord)(using executionContext))
        credential = credential0.withResourceAttributes(ResourceAttributes(activationStatus = ActivationStatus.Active))
        _ <- entity_create(credential)
      yield
        OperationResponse(created.toRecord)

    protected final def update_user_status(
      record: Record,
      forcedStatus: Option[String]
    ): ExecUowM[OperationResponse] =
      for
        userid <- exec_from(_required_entity_id(record, List("userAccountId", "id")))
        user <- entity_load[UserAccountEntity](userid)
        targetstatus <- forcedStatus match
          case Some(s) => exec_from(ComponentFactory.parseStatus(s))
          case None => exec_from(_required_status(record))
        suspensionreason <- exec_from(_optional_string(record, List("suspensionReason")))
        _ <- exec_from(ComponentFactory.requireTransition(user.status, targetstatus))
        _ <- _update_user_account_fields(
          userid,
          ComponentFactory.statusUpdateFields(targetstatus, suspensionreason)(using executionContext)
        )
        _ <- if (ComponentFactory.isAuthenticatable(targetstatus))
          exec_pure(())
        else
          _revoke_all_access_sessions(userid).flatMap(_ => _revoke_all_refresh_sessions(userid))
      yield
        OperationResponse.void

    protected final def delete_user_account(record: Record): ExecUowM[OperationResponse] =
      for
        userid <- exec_from(_required_entity_id(record, List("userAccountId", "id")))
        _ <- _revoke_all_access_sessions(userid)
        _ <- _revoke_all_refresh_sessions(userid)
        credentials <- _credentials_for_user(userid)
        _ <- _delete_credentials(credentials)
        _ <- exec_from(_remove_logged_in_user(userid))
        _ <- entity_delete(userid)
      yield
        OperationResponse.void

    protected final def list_user_accounts(record: Record): ExecUowM[OperationResponse] =
      for
        status <- exec_from(_optional_status(record))
        email <- exec_from(_optional_string(record, List("email")))
        emailaddress <- exec_from(email.traverse(EmailAddress.parse))
        loginname <- exec_from(_optional_string(record, List("loginName")))
        offset <- exec_from(_optional_int(record, List("offset")))
        limit <- exec_from(_optional_int(record, List("limit")))
        condition = UserAccountQuery(
          id = Condition.any[EntityId],
          name = Condition.any[Name],
          title = Condition.any[I18nTitle],
          email = emailaddress.map(Condition.is[EmailAddress]).getOrElse(Condition.any[EmailAddress]),
          loginName = loginname.map(UserAccountLoginName.apply).map(Condition.is[UserAccountLoginName]).getOrElse(Condition.any[UserAccountLoginName]),
          emailVerifiedAt = Condition.any[Instant],
          phoneNumber = Condition.any[PhoneNumber],
          locale = Condition.any[java.util.Locale],
          timeZone = Condition.any[java.util.TimeZone],
          phoneVerifiedAt = Condition.any[Instant],
          lastLoginAt = Condition.any[Instant],
          passwordChangedAt = Condition.any[Instant],
          suspendedAt = Condition.any[Instant],
          suspendedBy = Condition.any[UserAccountSuspendedBy],
          suspensionReason = Condition.any[UserAccountSuspensionReason],
          status = status.map(Condition.is[UserAccountStatus]).getOrElse(Condition.any[UserAccountStatus])
        )
        query = Query.plan(condition, limit = limit, offset = offset)
        result <- entity_search[UserAccountEntity](UserAccountQuery.collectionId, query)
      yield
        OperationResponse.create(result)

    protected final def login(record: Record): ExecUowM[OperationResponse] =
      for
        identifier <- exec_from(required_string(record, List("identifier", "username", "email", "loginName", "handle")))
        password <- exec_from(required_string(record, List("password")))
        user <- _user_by_login_identifier(identifier)
        _ <- exec_from(ComponentFactory.requireAuthenticatable(user))
        credential <- _credential_by_user_and_password(user.id, password)
        response <-
          if ComponentFactory.isTwoFactorEnrolled(user.id) then
            for
              challenge <- exec_from(ComponentFactory._issue_two_factor_login_challenge(user.id, user.email.value, user.loginName.map(_.value).getOrElse(user.email.value))(using executionContext))
              _ <- exec_from(_send_email_notification(
                recipient = user.email.value,
                subject = "Your Textus verification code",
                body = s"Use verification code ${challenge.code}. Challenge ID: ${challenge.challengeid}.",
                templateid = Some("two-factor-login"),
                attributes = Map(
                  "challengeId" -> challenge.challengeid,
                  "code" -> challenge.code,
                  "handle" -> user.loginName.map(_.value).getOrElse(user.email.value)
                )
              ))
            yield
              OperationResponse(
                Record.data(
                  "userAccountId" -> user.id,
                  "credentialId" -> credential.id,
                  "twoFactorRequired" -> true,
                  "challengeId" -> challenge.challengeid,
                  "channel" -> "email",
                  "authenticated" -> false
                )
              )
          else
            _issue_login_response(user, credential.id)
      yield
        response

    protected final def logout(record: Record): ExecUowM[OperationResponse] =
      for
        userid <- exec_from(_required_entity_id(record, List("userAccountId", "id")))
        _ <- _require_user_session(userid)
        accesssession <- _require_current_access_session(userid)
        _ <- _revoke_access_session(accesssession.id)
        _ <- _revoke_linked_refresh_session(accesssession)
        _ <- exec_from(_remove_logged_in_user(userid))
      yield
        OperationResponse.void

    protected final def logout_all(record: Record): ExecUowM[OperationResponse] =
      for
        userid <- exec_from(_required_entity_id(record, List("userAccountId", "id")))
        _ <- _revoke_all_access_sessions(userid)
        _ <- _revoke_all_refresh_sessions(userid)
        _ <- exec_from(_remove_logged_in_user(userid))
      yield
        OperationResponse.void

    protected final def refresh_access_token(record: Record): ExecUowM[OperationResponse] =
      for
        refreshtoken <- exec_from(required_string(record, List("refreshToken")))
        refreshsession <- _active_refresh_session_by_token(refreshtoken)
        user <- entity_load[UserAccountEntity](refreshsession.userAccountId)
        _ <- exec_from(ComponentFactory.requireAuthenticatable(user))
        _ <- _revoke_refresh_session_as_rotated(refreshsession.id)
        refreshissued <- _issue_refresh_session(
          refreshsession.userAccountId,
          None,
          _client_id_from_security_context().orElse(refreshsession.clientId.map(_.value)),
          _device_info_from_security_context().orElse(refreshsession.deviceInfo.map(_.value)),
          _ip_address_from_security_context().orElse(refreshsession.ipAddress.map(_.value)),
          _user_agent_from_security_context().orElse(refreshsession.userAgent.map(_.value)),
          predecessor = Some(refreshsession.id)
        )
        accessissued <- _issue_access_session(
          refreshsession.userAccountId,
          None,
          Some(refreshissued.sessionid),
          _client_id_from_security_context().orElse(refreshsession.clientId.map(_.value)),
          _device_info_from_security_context().orElse(refreshsession.deviceInfo.map(_.value)),
          _ip_address_from_security_context().orElse(refreshsession.ipAddress.map(_.value)),
          _user_agent_from_security_context().orElse(refreshsession.userAgent.map(_.value))
        )
        _ <- exec_from(_add_logged_in_user_for_user_id(refreshsession.userAccountId))
      yield
        OperationResponse(
          Record.data(
            "userAccountId" -> refreshsession.userAccountId,
            "accessSessionId" -> ComponentFactory.sessionIdValue(accessissued.sessionid),
            "accessToken" -> accessissued.rawtoken,
            "refreshSessionId" -> ComponentFactory.sessionIdValue(refreshissued.sessionid),
            "refreshToken" -> refreshissued.rawtoken,
            "authenticated" -> true
          )
        )

    protected final def change_password(record: Record): ExecUowM[OperationResponse] =
      for
        userid <- exec_from(_required_entity_id(record, List("userAccountId", "id")))
        current <- exec_from(required_string(record, List("currentPassword")))
        next <- exec_from(required_string(record, List("newPassword")))
        credential <- _credential_by_user_and_password(userid, current)
        patch <- exec_from(CredentialUpdate.createC(Record.dataAuto("passwordHash" -> _password_hash(next))))
        _ <- entity_update(credential.id, patch)
        _ <- _update_password_changed_at(userid)
        _ <- _revoke_all_access_sessions(userid)
        _ <- _revoke_all_refresh_sessions(userid)
      yield
        OperationResponse.void

    protected final def get_my_account(record: Record): ExecUowM[OperationResponse] =
      for
        userid <- exec_from(_current_user_id(record))
        user <- entity_load[UserAccountEntity](userid)
      yield
        OperationResponse(_public_user_record(user))

    protected final def verify_my_email(record: Record): ExecUowM[OperationResponse] =
      for
        userid <- exec_from(_current_user_id(record))
        user <- _raw_user_account_record(userid)
        prooftoken <- exec_from(required_string(record, List("proofToken")))
        _ <- exec_from(ComponentFactory.requirePromotionProofToken(prooftoken))
        _ <- exec_from(ComponentFactory.requireEmailVerificationPending(user))
        _ <- _update_email_verified_at(userid)
      yield
        OperationResponse.void

    protected final def verify_my_phone(record: Record): ExecUowM[OperationResponse] =
      for
        userid <- exec_from(_current_user_id(record))
        user <- _raw_user_account_record(userid)
        phonenumber <- exec_from(required_string(record, List("phoneNumber")))
        prooftoken <- exec_from(required_string(record, List("proofToken")))
        _ <- exec_from(ComponentFactory.requirePromotionProofToken(prooftoken))
        _ <- exec_from(ComponentFactory.requirePhoneVerificationPending(user, phonenumber))
        _ <- _update_phone_verification(userid, phonenumber)
      yield
        OperationResponse.void

    protected final def request_password_reset(record: Record): ExecUowM[OperationResponse] =
      for
        email <- exec_from(required_string(record, List("email", "identifier")))
        _users <- _raw_user_accounts_by_email(email)
        _ <- _users.headOption match
          case Some(user) =>
            for
              _ <- exec_from(ComponentFactory.requireAuthenticatable(user))
              token <- exec_from(ComponentFactory._issue_password_reset_token(user.id, user.email.value, user.loginName.map(_.value).getOrElse(user.email.value))(using executionContext))
              _ <- exec_from(_send_email_notification(
                recipient = user.email.value,
                subject = "Reset your Textus password",
                body = s"Open /web/textus-user-account/password-reset/confirm?token=${token.token} to continue.",
                templateid = Some("password-reset"),
                attributes = Map(
                  "resetToken" -> token.token,
                  "handle" -> user.loginName.map(_.value).getOrElse(user.email.value)
                )
              ))
            yield
              ()
          case None => exec_from(Consequence.unit)
      yield
        OperationResponse(Record.data("accepted" -> true))

    protected final def confirm_password_reset(record: Record): ExecUowM[OperationResponse] =
      for
        token <- exec_from(required_string(record, List("token", "resetToken")))
        next <- exec_from(required_string(record, List("newPassword", "password")))
        reset <- exec_from(ComponentFactory._consume_password_reset_token(token))
        credentials <- _raw_credentials_by_user(reset.userid)
        credential <- exec_from(_first_or_failure(credentials, s"credential not found for user: ${reset.userid.print}"))
        _ <- _update_credential_fields_direct(
          credential.id,
          Record.dataAuto("passwordHash" -> _password_hash(next))
        )
        _ <- _update_password_changed_at(reset.userid)
        _ <- _revoke_all_access_sessions(reset.userid)
        _ <- _revoke_all_refresh_sessions(reset.userid)
      yield
        OperationResponse(Record.data("reset" -> true))

    protected final def enroll_two_factor(record: Record): ExecUowM[OperationResponse] =
      for
        userid <- exec_from(_current_user_id(record))
        userrecord <- _raw_user_account_record(userid)
        user <- exec_from(UserAccountEntity.createC(userrecord))
        _ <- exec_from(ComponentFactory._enroll_two_factor(user.id, user.email.value, user.loginName.map(_.value).getOrElse(user.email.value)))
        _ <- exec_from(_send_email_notification(
          recipient = user.email.value,
          subject = "Two-factor authentication enabled",
          body = s"Email verification codes are now required for ${user.loginName.map(_.value).getOrElse(user.email.value)}.",
          templateid = Some("two-factor-enrolled"),
          attributes = Map("handle" -> user.loginName.map(_.value).getOrElse(user.email.value))
        ))
      yield
        OperationResponse(Record.data("enrolled" -> true, "channel" -> "email"))

    protected final def verify_two_factor_login(record: Record): ExecUowM[OperationResponse] =
      for
        challengeid <- exec_from(required_string(record, List("challengeId")))
        code <- exec_from(required_string(record, List("code", "verificationCode")))
        challenge <- exec_from(ComponentFactory._verify_two_factor_login_challenge(challengeid, code))
        userrecord <- _raw_user_account_record(challenge.userid)
        user <- exec_from(UserAccountEntity.createC(userrecord))
        credentials <- _raw_credentials_by_user(user.id)
        credential <- exec_from(_first_or_failure(credentials, s"credential not found for user: ${user.id.print}"))
        response <- _issue_login_response(user, credential.id)
      yield
        response

    protected final def require_management_privilege(): Consequence[Unit] =
      ComponentFactory.requireManagementPrivilege(using executionContext)

    private def _with_default_status(record: Record, defaultstatus: Option[String]): Record =
      defaultstatus match
        case Some(status) if !_has_string_value(record, List("status")) =>
          record ++ Record.data("status" -> status)
        case _ =>
          record

    private def _with_registration_email(record: Record): Consequence[Record] =
      if _has_string_value(record, List("email")) then
        Consequence.success(record)
      else
        required_string(record, List("identifier")).map { identifier =>
          record ++ Record.data("email" -> identifier)
        }

    private def _user_by_email(email: String): ExecUowM[UserAccountEntity] =
      for
        _users <- _raw_user_accounts_by_email(email)
        user <- exec_from(_first_or_failure(_users, s"user account not found by email: $email"))
      yield
        user

    private def _user_by_login_identifier(identifier: String): ExecUowM[UserAccountEntity] =
      if identifier.contains("@") then _user_by_email(identifier) else _user_by_login_name(identifier)

    private def _require_email_available(email: String): ExecUowM[Unit] =
      for
        _users <- _raw_user_accounts_by_email(email)
        _ <- exec_from(ComponentFactory.requireEmailAvailable(email, _users))
      yield
        ()

    private def _raw_user_accounts_by_login_name(loginname: String): ExecUowM[Vector[UserAccountEntity]] =
      for
        records <- _raw_records(UserAccountQuery.collectionId)
        users <- exec_from(records.traverse(UserAccountEntity.createC))
      yield
        users.filter(_.loginName.exists(_.value == loginname))

    private def _user_by_login_name(loginname: String): ExecUowM[UserAccountEntity] =
      for
        _users <- _raw_user_accounts_by_login_name(loginname)
        user <- exec_from(_first_or_failure(_users, s"user account not found by loginName: $loginname"))
      yield
        user

    private def _require_login_name_available(loginname: String): ExecUowM[Unit] =
      for
        _users <- _raw_user_accounts_by_login_name(loginname)
        _ <- exec_from(ComponentFactory.requireLoginNameAvailable(loginname, _users))
      yield
        ()

    private def _send_email_notification(
      recipient: String,
      subject: String,
      body: String,
      templateid: Option[String] = None,
      attributes: Map[String, String] = Map.empty
    ): Consequence[Unit] =
      val base = component.map(_.logic.executionContext()).getOrElse(executionContext)
      MessageDeliveryProviderRuntime.send(
        base,
        UnifiedMessage(
          channel = DeliveryChannel.Email,
          recipient = recipient,
          subject = Some(subject),
          body = body,
          templateId = templateid,
          attributes = attributes
        )
      ).map(_ => ())

    private def _issue_login_response(
      user: UserAccountEntity,
      credentialid: EntityId
    ): ExecUowM[OperationResponse] =
      for
        refreshissued <- _issue_refresh_session(
          user.id,
          None,
          _client_id_from_security_context(),
          _device_info_from_security_context(),
          _ip_address_from_security_context(),
          _user_agent_from_security_context()
        )
        issued <- _issue_access_session(
          user.id,
          None,
          Some(refreshissued.sessionid),
          _client_id_from_security_context(),
          _device_info_from_security_context(),
          _ip_address_from_security_context(),
          _user_agent_from_security_context()
        )
        _ <- _update_last_login_at(user.id)
        _ <- exec_from(_add_logged_in_user(user))
      yield
        OperationResponse(
          Record.data(
            "userAccountId" -> user.id,
            "credentialId" -> credentialid,
            "accessSessionId" -> ComponentFactory.sessionIdValue(issued.sessionid),
            "accessToken" -> issued.rawtoken,
            "refreshSessionId" -> ComponentFactory.sessionIdValue(refreshissued.sessionid),
            "refreshToken" -> refreshissued.rawtoken,
            "authenticated" -> true
          )
        )

    private def _public_user_record(user: UserAccountEntity): Record =
      ComponentFactory.normalizeDataStoreRecord(user.toRecord()) ++ Record.data("handle" -> user.loginName.map(_.value).orNull)

    protected final def lookup_user_by_login_name(record: Record): ExecUowM[OperationResponse] =
      for
        loginname <- exec_from(required_string(record, List("loginName")))
        user <- _user_by_login_name(loginname)
        _ <- exec_from(ComponentFactory.requireAuthenticatable(user))
      yield
        OperationResponse(_public_user_record(user))

    private def _credentials_for_user(userid: EntityId): ExecUowM[Vector[CredentialEntity]] =
      val query = CredentialQuery(
        id = Condition.any[EntityId],
        name = Condition.any[Name],
        title = Condition.any[I18nTitle],
        userAccountId = Condition.is(userid),
        passwordHash = Condition.any[UserAccountPasswordHash]
      )
      entity_search[CredentialEntity](CredentialQuery.collectionId, Query(query)).map(_.data)

    private def _access_sessions_for_user(userid: EntityId): ExecUowM[Vector[AccessSessionEntity]] =
      val query = AccessSessionQuery(
        id = Condition.any[EntityId],
        name = Condition.any[Name],
        title = Condition.any[I18nTitle],
        userAccountId = Condition.is(userid),
        refreshSessionId = Condition.any[UserAccountSessionReference],
        tokenHash = Condition.any[UserAccountTokenHash],
        issuedAt = Condition.any[Instant],
        expiresAt = Condition.any[Instant],
        revokedAt = Condition.any[Instant],
        lastAccessedAt = Condition.any[Instant],
        clientId = Condition.any[UserAccountClientId],
        deviceInfo = Condition.any[UserAccountDeviceInfo],
        ipAddress = Condition.any[IpAddress],
        userAgent = Condition.any[UserAccountUserAgent]
      )
      entity_search[AccessSessionEntity](AccessSessionQuery.collectionId, Query(query)).map(_.data)

    private def _refresh_sessions_for_user(userid: EntityId): ExecUowM[Vector[RefreshSessionEntity]] =
      val query = RefreshSessionQuery(
        id = Condition.any[EntityId],
        name = Condition.any[Name],
        title = Condition.any[I18nTitle],
        userAccountId = Condition.is(userid),
        successorSessionId = Condition.any[UserAccountSessionReference],
        tokenHash = Condition.any[UserAccountTokenHash],
        issuedAt = Condition.any[Instant],
        expiresAt = Condition.any[Instant],
        revokedAt = Condition.any[Instant],
        rotatedAt = Condition.any[Instant],
        clientId = Condition.any[UserAccountClientId],
        deviceInfo = Condition.any[UserAccountDeviceInfo],
        ipAddress = Condition.any[IpAddress],
        userAgent = Condition.any[UserAccountUserAgent]
      )
      entity_search[RefreshSessionEntity](RefreshSessionQuery.collectionId, Query(query)).map(_.data)

    private def _credential_by_user_and_password(
      userid: EntityId,
      password: String
    ): ExecUowM[CredentialEntity] =
      for
        credentials <- _raw_credentials_by_user_and_password(userid, _password_hash(password))
        credential <- exec_from(_first_or_failure(credentials, "invalid credentials"))
      yield
        credential

    private def _raw_user_accounts_by_email(email: String): ExecUowM[Vector[UserAccountEntity]] =
      for
        records <- _raw_records(UserAccountQuery.collectionId)
        users <- exec_from(records.traverse(UserAccountEntity.createC))
      yield
        users.filter(_.email.value == email)

    private def _raw_credentials_by_user(
      userid: EntityId
    ): ExecUowM[Vector[CredentialEntity]] =
      for
        records <- _raw_records(CredentialQuery.collectionId)
        credentials <- exec_from(records.traverse(CredentialEntity.createC))
      yield
        credentials.filter(_.userAccountId == userid)

    private def _raw_credentials_by_user_and_password(
      userid: EntityId,
      hashedpassword: String
    ): ExecUowM[Vector[CredentialEntity]] =
      for
        records <- _raw_records(CredentialQuery.collectionId)
        credentials <- exec_from(records.traverse(CredentialEntity.createC))
      yield
        credentials.filter(x => x.userAccountId == userid && x.passwordHash.value == hashedpassword)

    private def _raw_access_sessions_by_token_hash(
      hashedtoken: String
    ): ExecUowM[Vector[AccessSessionEntity]] =
      for
        records <- _raw_records(AccessSessionQuery.collectionId)
        sessions <- exec_from(records.traverse(AccessSessionEntity.createC))
      yield
        sessions.filter(_.tokenHash.value == hashedtoken)

    private def _raw_refresh_sessions_by_token_hash(
      hashedtoken: String
    ): ExecUowM[Vector[RefreshSessionEntity]] =
      for
        records <- _raw_records(RefreshSessionQuery.collectionId)
        sessions <- exec_from(records.traverse(RefreshSessionEntity.createC))
      yield
        sessions.filter(_.tokenHash.value == hashedtoken)

    private def _raw_access_sessions_for_user(
      userid: EntityId
    ): ExecUowM[Vector[AccessSessionEntity]] =
      for
        records <- _raw_records(AccessSessionQuery.collectionId)
        sessions <- exec_from(records.traverse(AccessSessionEntity.createC))
      yield
        sessions.filter(_.userAccountId == userid)

    private def _raw_refresh_sessions_for_user(
      userid: EntityId
    ): ExecUowM[Vector[RefreshSessionEntity]] =
      for
        records <- _raw_records(RefreshSessionQuery.collectionId)
        sessions <- exec_from(records.traverse(RefreshSessionEntity.createC))
      yield
        sessions.filter(_.userAccountId == userid)

    private def _raw_user_account_record(userid: EntityId): ExecUowM[Record] =
      ensure_component_application_datastore()
      exec_from {
        for
          cid <- executionContext.entityStoreSpace.dataStoreCollection(UserAccountQuery.collectionId)
          ds <- executionContext.dataStoreSpace.dataStore(cid)
          recordoption <- ds.load(
            cid,
            org.goldenport.cncf.datastore.DataStore.EntryId(userid)
          )(using executionContext)
          record <- recordoption match
            case Some(x) => Consequence.success(x)
            case None => Consequence.entityNotFound(s"User account not found: ${userid.print}")
        yield
          _normalize_data_store_record(record)
      }

    private def _raw_records(collectionid: org.simplemodeling.model.datatype.EntityCollectionId): ExecUowM[Vector[Record]] =
      ensure_component_application_datastore()
      exec_from {
        for
          cid <- executionContext.entityStoreSpace.dataStoreCollection(collectionid)
          result <- executionContext.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))(using executionContext)
        yield
          result.records.toVector.map(_normalize_data_store_record)
      }

    private def _normalize_data_store_record(record: Record): Record =
      ComponentFactory.normalizeDataStoreRecord(record)

    private def _entity_id_of(record: Record): Consequence[EntityId] =
      record
        .getAsC[EntityId]("id")
        .flatMap(x => Consequence.successOrPropertyNotFound("id", x))

    private def _delete_credentials(credentials: Vector[CredentialEntity]): ExecUowM[Unit] =
      credentials.foldLeft(exec_pure(())) { (z, credential) =>
        z.flatMap(_ => entity_delete_hard(credential.id))
      }

    private def _revoke_all_access_sessions(userid: EntityId): ExecUowM[Unit] =
      for
        sessions <- _raw_access_sessions_for_user(userid)
        _ <- sessions.foldLeft(exec_pure(())) { (z, session) =>
          z.flatMap(_ => _revoke_access_session(session.id))
        }
      yield
        ()

    private def _revoke_all_refresh_sessions(userid: EntityId): ExecUowM[Unit] =
      for
        sessions <- _raw_refresh_sessions_for_user(userid)
        _ <- sessions.foldLeft(exec_pure(())) { (z, session) =>
          z.flatMap(_ => _revoke_refresh_session(session.id))
        }
      yield
        ()

    private def _issue_access_session(
      userid: EntityId,
      requestedtoken: Option[String],
      refreshsessionid: Option[EntityId],
      clientid: Option[String],
      deviceinfo: Option[String],
      ipaddress: Option[String],
      useragent: Option[String]
    ): ExecUowM[ComponentFactory.IssuedAccessSession] =
      for
        now <- exec_pure(Instant.now)
        rawtoken <- exec_pure(requestedtoken.filter(_.trim.nonEmpty).getOrElse(ComponentFactory.generateToken("user-account.access-session-token")(using executionContext)))
        sessionrecord = Record.dataAuto(
          "id" -> ComponentFactory.generateSessionEntityId(AccessSessionQuery.collectionId)(using executionContext).print,
          "userAccountId" -> userid,
          "refreshSessionId" -> refreshsessionid.map(_.print),
          "tokenHash" -> _token_hash(rawtoken),
          "issuedAt" -> now.toString,
          "expiresAt" -> now.plusSeconds(ComponentFactory.ACCESS_SESSION_TTL_SECONDS.toLong).toString,
          "clientId" -> clientid,
          "deviceInfo" -> deviceinfo,
          "ipAddress" -> ipaddress,
          "userAgent" -> useragent
        )
        session0 <- exec_from(AccessSessionCreate.createC(sessionrecord))
        session = session0.withResourceAttributes(ResourceAttributes(activationStatus = ActivationStatus.Active))
        created <- entity_create(session)
      yield
        ComponentFactory.IssuedAccessSession(created.id, rawtoken)

    private def _issue_refresh_session(
      userid: EntityId,
      requestedtoken: Option[String],
      clientid: Option[String],
      deviceinfo: Option[String],
      ipaddress: Option[String],
      useragent: Option[String],
      predecessor: Option[EntityId] = None
    ): ExecUowM[ComponentFactory.IssuedRefreshSession] =
      for
        now <- exec_pure(Instant.now)
        rawtoken <- exec_pure(requestedtoken.filter(_.trim.nonEmpty).getOrElse(ComponentFactory.generateToken("user-account.refresh-session-token")(using executionContext)))
        sessionrecord = Record.dataAuto(
          "id" -> ComponentFactory.generateSessionEntityId(RefreshSessionQuery.collectionId)(using executionContext).print,
          "userAccountId" -> userid,
          "tokenHash" -> _token_hash(rawtoken),
          "issuedAt" -> now.toString,
          "expiresAt" -> now.plusSeconds(ComponentFactory.REFRESH_SESSION_TTL_SECONDS.toLong).toString,
          "clientId" -> clientid,
          "deviceInfo" -> deviceinfo,
          "ipAddress" -> ipaddress,
          "userAgent" -> useragent,
        )
        session0 <- exec_from(RefreshSessionCreate.createC(sessionrecord))
        session = session0.withResourceAttributes(ResourceAttributes(activationStatus = ActivationStatus.Active))
        created <- entity_create(session)
        _ <- predecessor match
          case Some(previousid) => _update_refresh_successor(previousid, created.id)
          case None => exec_pure(())
      yield
        ComponentFactory.IssuedRefreshSession(created.id, rawtoken)

    private def _require_current_access_session(userid: EntityId): ExecUowM[AccessSessionEntity] =
      _current_access_session_reference() match
        case Some(sessionid) =>
          for
            session <- exec_from(ComponentFactory._load_access_session_by_id(sessionid)(using executionContext))
            _ <- exec_from(_require_matching_active_access_session(userid, session))
          yield
            session
        case None =>
          _current_access_token() match
            case Some(token) =>
              for
                sessions <- _raw_access_sessions_by_token_hash(_token_hash(token))
                session <- exec_from(
                  sessions.find(session => session.userAccountId == userid && ComponentFactory._is_active_access_session(session)) match
                    case Some(x) => Consequence.success(x)
                    case None => Consequence.securityAuthenticationRequired("No current access session matches the target account.")
                )
              yield
                session
            case None =>
              exec_from(Consequence.securityAuthenticationRequired("No current access session is available for logout."))

    private def _current_access_session_reference(): Option[String] =
      executionContext.security.session
        .filter(_.tokenKind.forall(_.equalsIgnoreCase("access")))
        .flatMap(_.sessionId)
        .filter(_.trim.nonEmpty)

    private def _require_matching_active_access_session(
      userid: EntityId,
      session: AccessSessionEntity
    ): Consequence[Unit] =
      if (session.userAccountId != userid)
        Consequence.securityPermissionDenied("Current access session does not belong to the target account.")
      else if (!ComponentFactory._is_active_access_session(session))
        Consequence.securityAuthenticationRequired("Current access session is not active.")
      else
        Consequence.unit

    private def _revoke_linked_refresh_session(accesssession: AccessSessionEntity): ExecUowM[Unit] =
      accesssession.refreshSessionId match
        case Some(refreshid) =>
          for
            id <- exec_from(EntityId.parse(refreshid.value))
            _ <- _revoke_refresh_session(id)
          yield
            ()
        case None =>
          _current_refresh_token() match
            case Some(token) =>
              for
                sessions <- _raw_refresh_sessions_by_token_hash(_token_hash(token))
                _ <- sessions.find(_.userAccountId == accesssession.userAccountId) match
                  case Some(session) => _revoke_refresh_session(session.id)
                  case None => exec_pure(())
              yield
                ()
            case None =>
              exec_pure(())

    private def _revoke_access_session(sessionid: EntityId): ExecUowM[Unit] =
      for
        now <- exec_pure(Instant.now)
        _ <- _update_access_session_fields_direct(
          sessionid,
          Record.dataAuto(
            "revokedAt" -> now,
            "lastAccessedAt" -> now
          )
        )
      yield
        ()

    private def _revoke_refresh_session(sessionid: EntityId): ExecUowM[Unit] =
      for
        now <- exec_pure(Instant.now)
        _ <- _update_refresh_session_fields_direct(
          sessionid,
          Record.dataAuto("revokedAt" -> now)
        )
      yield
        ()

    private def _revoke_refresh_session_as_rotated(sessionid: EntityId): ExecUowM[Unit] =
      for
        now <- exec_pure(Instant.now)
        _ <- _update_refresh_session_fields_direct(
          sessionid,
          Record.dataAuto(
            "revokedAt" -> now,
            "rotatedAt" -> now
          )
        )
      yield
        ()

    private def _update_refresh_successor(previousid: EntityId, successorid: EntityId): ExecUowM[Unit] =
      for
        _ <- _update_refresh_session_fields_direct(
          previousid,
          Record.dataAuto("successorSessionId" -> successorid.print)
        )
      yield
        ()

    private def _require_user_session(userid: EntityId): ExecUowM[Unit] =
      exec_from(ComponentFactory.requireLoggedIn(userid)(using executionContext))

    private def _active_refresh_session_by_token(refreshtoken: String): ExecUowM[RefreshSessionEntity] =
      for
        sessions <- _raw_refresh_sessions_by_token_hash(_token_hash(refreshtoken))
        session <- sessions.find(ComponentFactory.isActiveRefreshSession) match
          case Some(x) =>
            exec_pure(x)
          case None =>
            _handle_refresh_token_reuse_or_failure(sessions)
      yield
        session

    private def _handle_refresh_token_reuse_or_failure(
      sessions: Vector[RefreshSessionEntity]
    ): ExecUowM[RefreshSessionEntity] =
      if (sessions.exists(ComponentFactory._is_reused_refresh_session))
        for
          _ <- sessions.headOption match
            case Some(session) =>
              _revoke_all_access_sessions(session.userAccountId).flatMap(_ => _revoke_all_refresh_sessions(session.userAccountId))
            case None =>
              exec_pure(())
          session <- exec_from(Consequence.securityPermissionDenied[RefreshSessionEntity]("refresh token reuse detected"))
        yield
          session
      else
        exec_from(Consequence.securityPermissionDenied("invalid refresh token"))

    private def _update_last_login_at(userid: EntityId): ExecUowM[Unit] =
      for
        _ <- _update_user_account_fields_direct(
          userid,
          Record.dataAuto("lastLoginAt" -> Instant.now)
        )
      yield
        ()

    private def _update_password_changed_at(userid: EntityId): ExecUowM[Unit] =
      for
        _ <- _update_user_account_fields_direct(
          userid,
          Record.dataAuto("passwordChangedAt" -> Instant.now)
        )
      yield
        ()

    private def _update_email_verified_at(userid: EntityId): ExecUowM[Unit] =
      for
        _ <- _update_user_account_fields_direct(
          userid,
          Record.dataAuto("emailVerifiedAt" -> Instant.now)
        )
      yield
        ()

    private def _update_phone_verification(userid: EntityId, phonenumber: String): ExecUowM[Unit] =
      for
        _ <- _update_user_account_fields_direct(
          userid,
          Record.dataAuto(
            "phoneNumber" -> phonenumber,
            "phoneVerifiedAt" -> Instant.now
          )
        )
      yield
        ()

    private def _update_user_account_fields(
      userid: EntityId,
      changes: Record
    ): ExecUowM[Unit] =
      for
        patch <- exec_from(UserAccountUpdate.createC(changes))
        _ <- entity_update(userid, patch)
      yield
        ()

    private def _update_user_account_fields(
      userid: EntityId,
      patch: UserAccountUpdate
    ): ExecUowM[Unit] =
      entity_update(userid, patch).map(_ => ())

    private def _update_user_account_fields_direct(
      userid: EntityId,
      changes: Record
    ): ExecUowM[Unit] =
      exec_from {
        for
          cid <- executionContext.entityStoreSpace.dataStoreCollection(UserAccountQuery.collectionId)
          ds <- executionContext.dataStoreSpace.dataStore(cid)
          _ <- ds.update(
            cid,
            org.goldenport.cncf.datastore.DataStore.EntryId(userid),
            ComponentFactory._data_store_update_record(changes)
          )(using executionContext)
        yield
          ()
      }

    private def _update_refresh_session_fields_direct(
      sessionid: EntityId,
      changes: Record
    ): ExecUowM[Unit] =
      exec_from {
        for
          cid <- executionContext.entityStoreSpace.dataStoreCollection(RefreshSessionQuery.collectionId)
          ds <- executionContext.dataStoreSpace.dataStore(cid)
          _ <- ds.update(
            cid,
            org.goldenport.cncf.datastore.DataStore.EntryId(sessionid),
            ComponentFactory._data_store_update_record(changes)
          )(using executionContext)
        yield
          ()
      }

    private def _update_access_session_fields_direct(
      sessionid: EntityId,
      changes: Record
    ): ExecUowM[Unit] =
      exec_from {
        for
          cid <- executionContext.entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId)
          ds <- executionContext.dataStoreSpace.dataStore(cid)
          _ <- ds.update(
            cid,
            org.goldenport.cncf.datastore.DataStore.EntryId(sessionid),
            ComponentFactory._data_store_update_record(changes)
          )(using executionContext)
        yield
          ()
      }

    private def _update_credential_fields_direct(
      credentialid: EntityId,
      changes: Record
    ): ExecUowM[Unit] =
      exec_from {
        for
          cid <- executionContext.entityStoreSpace.dataStoreCollection(CredentialQuery.collectionId)
          ds <- executionContext.dataStoreSpace.dataStore(cid)
          _ <- ds.update(
            cid,
            org.goldenport.cncf.datastore.DataStore.EntryId(credentialid),
            ComponentFactory._data_store_update_record(changes)
          )(using executionContext)
        yield
          ()
      }

    private def _password_hash(password: String): String =
      _token_hash(password)

    private def _token_hash(token: String): String =
      val digest = MessageDigest.getInstance("SHA-256")
      val bytes = digest.digest(token.getBytes(StandardCharsets.UTF_8))
      bytes.map(b => f"${b & 0xff}%02x").mkString

    private def _current_access_token(): Option[String] =
      executionContext.security.principal.attributes.get("accessToken")
        .filter(_.trim.nonEmpty)

    private def _current_refresh_token(): Option[String] =
      executionContext.security.principal.attributes.get("refreshToken")
        .filter(_.trim.nonEmpty)

    private def _access_token_from_security_context(): Option[String] =
      _current_access_token()

    private def _refresh_token_from_security_context(): Option[String] =
      _current_refresh_token()

    private def _client_id_from_security_context(): Option[String] =
      executionContext.security.principal.attributes.get("clientId")
        .filter(_.trim.nonEmpty)

    private def _device_info_from_security_context(): Option[String] =
      executionContext.security.principal.attributes.get("deviceInfo")
        .filter(_.trim.nonEmpty)

    private def _ip_address_from_security_context(): Option[String] =
      executionContext.security.principal.attributes.get("ipAddress")
        .filter(_.trim.nonEmpty)

    private def _user_agent_from_security_context(): Option[String] =
      executionContext.security.principal.attributes.get("userAgent")
        .filter(_.trim.nonEmpty)

    private def _add_logged_in_user_for_user_id(userid: EntityId): Consequence[Unit] =
      ComponentFactory.addLoggedInUserForTest(userid)(using executionContext)

    private def _add_logged_in_user(user: UserAccountEntity): Consequence[Unit] =
      ComponentFactory.LoginWorkingSet.upsert(user)
      component
        .flatMap(_.entitySpace.entityOption[Any](UserAccountQuery.collectionId.name))
        .flatMap(_.storage.memoryRealm)
        .foreach(_.put(user))
      Consequence.unit

    private def _remove_logged_in_user(userid: EntityId): Consequence[Unit] =
      ComponentFactory.LoginWorkingSet.remove(userid)
      component
        .flatMap(_.entitySpace.entityOption[Any](UserAccountQuery.collectionId.name))
        .flatMap(_.storage.memoryRealm)
        .foreach(_.remove(userid))
      Consequence.unit

    protected final def required_string(record: Record, keys: List[String]): Consequence[String] =
      _record_get_as_c[String](record, keys).flatMap(v => Consequence.successOrPropertyNotFound(keys.head, v))

    private def _required_entity_id(record: Record, keys: List[String]): Consequence[EntityId] =
      _record_get_as_c[EntityId](record, keys).flatMap(v => Consequence.successOrPropertyNotFound(keys.head, v))

    private def _optional_string(record: Record, keys: List[String]): Consequence[Option[String]] =
      _record_get_as_c[String](record, keys)

    private def _optional_int(record: Record, keys: List[String]): Consequence[Option[Int]] =
      _record_get_as_c[Int](record, keys)

    private def _required_status(record: Record): Consequence[UserAccountStatus] =
      _record_get_as_c[UserAccountStatus](record, List("status")).flatMap(v => Consequence.successOrPropertyNotFound("status", v))

    private def _optional_status(record: Record): Consequence[Option[UserAccountStatus]] =
      _record_get_as_c[UserAccountStatus](record, List("status"))

    private def _current_user_id(record: Record): Consequence[EntityId] =
      _record_get_as_c[EntityId](record, List("userAccountId", "id")).flatMap {
        case Some(id) => ComponentFactory.currentLoggedInUserId(id)(using executionContext)
        case None => ComponentFactory.currentLoggedInUserId()(using executionContext)
      }

    private def _has_string_value(record: Record, keys: List[String]): Boolean =
      _record_get_as_c[String](record, keys) match
        case Consequence.Success(Some(_)) => true
        case _ => false

    private def _first_or_failure[A](xs: Vector[A], message: String): Consequence[A] =
      xs.headOption match
        case Some(s) => Consequence.success(s)
        case None => Consequence.argumentInvalid(message)

    private def _record_get_as_c[A](
      record: Record,
      keys: List[String]
    )(using vr: org.goldenport.convert.ValueReader[A]): Consequence[Option[A]] =
      val normalized = ComponentFactory.normalizeDataStoreRecord(record)
      keys.foldLeft(Consequence.success(Option.empty[A])) { (z, key) =>
        z.flatMap {
          case s @ Some(_) => Consequence.success(s)
          case None => normalized.getAsC[A](key)
        }
      }

  private final case class ProvisionalRegistrationActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserProvisionalRegistration
  ) extends UserService.ProvisionalRegistrationActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      create_user_and_credential(action.record, Some("provisional"))

  private final case class RegisterActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserRegister
  ) extends UserService.RegisterActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      create_user_and_credential(action.record, Some("registered"))

  private final case class PromoteToFormalRegistrationActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserPromoteToFormalRegistration
  ) extends UserService.PromoteToFormalRegistrationActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      for
        prooftoken <- exec_from(required_string(action.record, List("proofToken")))
        _ <- exec_from(ComponentFactory.requirePromotionProofToken(prooftoken))
        response <- update_user_status(action.record, Some("formal"))
      yield
        response

  private final case class LoginActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserLogin
  ) extends UserService.LoginActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      login(action.record)

  private final case class LogoutActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserLogout
  ) extends UserService.LogoutActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      logout(action.record)

  private final case class LogoutAllActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserLogoutAll
  ) extends UserService.LogoutAllActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      logout_all(action.record)

  private final case class RefreshAccessTokenActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserRefreshAccessToken
  ) extends UserService.RefreshAccessTokenActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      refresh_access_token(action.record)

  private final case class LoadUserProfileViewActionCallImpl(
    core: ActionCall.Core,
    override val action: UserAccountComponent.ViewService.LoadUserProfileQuery
  ) extends UserAccountComponent.ViewService.LoadUserProfileActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      for
        profile <- exec_from(
          EntityStore
            .standard()
            .load[UserProfileEntity](action.id)(using summon, ExecutionContext.withAggregateInternalRead(executionContext, true))
            .flatMap(x => Consequence.successOrEntityNotFound(x)(action.id))
        )
      yield
        OperationResponse(profile.toRecord())

  private final case class ChangePasswordActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserChangePassword
  ) extends UserService.ChangePasswordActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      change_password(action.record)

  private final case class GetMyAccountActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserGetMyAccount
  ) extends UserService.GetMyAccountActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      get_my_account(action.record)

  private final case class LookupUserByLoginNameActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserLookupByLoginName
  ) extends UserService.LookupUserByLoginNameActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      lookup_user_by_login_name(action.record)

  private final case class VerifyMyEmailActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserVerifyMyEmail
  ) extends UserService.VerifyMyEmailActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      verify_my_email(action.record)

  private final case class VerifyMyPhoneActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserVerifyMyPhone
  ) extends UserService.VerifyMyPhoneActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      verify_my_phone(action.record)

  private final case class RequestPasswordResetActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserRequestPasswordReset
  ) extends UserService.RequestPasswordResetActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      request_password_reset(action.record)

  private final case class ConfirmPasswordResetActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserConfirmPasswordReset
  ) extends UserService.ConfirmPasswordResetActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      confirm_password_reset(action.record)

  private final case class EnrollTwoFactorActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserEnrollTwoFactor
  ) extends UserService.EnrollTwoFactorActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      enroll_two_factor(action.record)

  private final case class VerifyTwoFactorLoginActionCallImpl(
    core: ActionCall.Core,
    override val action: UserService.UserVerifyTwoFactorLogin
  ) extends UserService.VerifyTwoFactorLoginActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      verify_two_factor_login(action.record)

  private final case class ManagementCreateUserAccountActionCallImpl(
    core: ActionCall.Core,
    override val action: ManagementService.AdminCreateUserAccount
  ) extends ManagementService.CreateUserAccountActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      for
        _ <- exec_from(require_management_privilege())
        response <- create_user_and_credential(action.record, Some("formal"))
      yield
        response

  private final case class ManagementUpdateUserStatusActionCallImpl(
    core: ActionCall.Core,
    override val action: ManagementService.AdminUpdateUserStatus
  ) extends ManagementService.UpdateUserStatusActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      for
        _ <- exec_from(require_management_privilege())
        response <- update_user_status(action.record, None)
      yield
        response

  private final case class ManagementDeleteUserAccountActionCallImpl(
    core: ActionCall.Core,
    override val action: ManagementService.AdminDeleteUserAccount
  ) extends ManagementService.DeleteUserAccountActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      for
        _ <- exec_from(require_management_privilege())
        response <- delete_user_account(action.record)
      yield
        response

  private final case class ManagementListUserAccountsActionCallImpl(
    core: ActionCall.Core,
    override val action: ManagementService.AdminListUserAccounts
  ) extends ManagementService.ListUserAccountsActionCall, UserAccountActionSupport:
    protected def build_Program: ExecUowM[OperationResponse] =
      for
        _ <- exec_from(require_management_privilege())
        response <- list_user_accounts(action.record)
      yield
        response

object ComponentFactory:
  private val _debug_auth_enabled_key: ComponentParameterKey[Boolean] =
    ComponentParameterKey.optionalBoolean(RuntimeConfig.DEBUG_AUTH_ENABLED_KEY)
  private val _debug_auth_seed_account_enabled_key: ComponentParameterKey[Boolean] =
    ComponentParameterKey.optionalBoolean(RuntimeConfig.DEBUG_AUTH_SEED_ACCOUNT_ENABLED_KEY)
  private val _debug_auth_auto_login_enabled_key: ComponentParameterKey[Boolean] =
    ComponentParameterKey.optionalBoolean(RuntimeConfig.DEBUG_AUTH_AUTO_LOGIN_ENABLED_KEY)
  private val _debug_auth_account_login_name_key: ComponentParameterKey[String] =
    ComponentParameterKey.optionalString(RuntimeConfig.DEBUG_AUTH_ACCOUNT_LOGIN_NAME_KEY)
  private val _debug_auth_account_email_key: ComponentParameterKey[String] =
    ComponentParameterKey.optionalString(RuntimeConfig.DEBUG_AUTH_ACCOUNT_EMAIL_KEY)
  private val _debug_auth_account_password_key: ComponentParameterKey[String] =
    ComponentParameterKey.optionalString(RuntimeConfig.DEBUG_AUTH_ACCOUNT_PASSWORD_KEY)
  private val _debug_auth_account_status_key: ComponentParameterKey[String] =
    ComponentParameterKey.optionalString(RuntimeConfig.DEBUG_AUTH_ACCOUNT_STATUS_KEY)
  private val _operation_mode_key: ComponentParameterKey[String] =
    ComponentParameterKey.optionalString(RuntimeConfig.operationModeKey)

  private val _debug_auth_parameter_declarations: Vector[ComponentParameterKey[?]] = Vector(
    _debug_auth_enabled_key,
    _debug_auth_seed_account_enabled_key,
    _debug_auth_auto_login_enabled_key,
    _debug_auth_account_login_name_key,
    _debug_auth_account_email_key,
    _debug_auth_account_password_key,
    _debug_auth_account_status_key,
    _operation_mode_key
  )

  private final case class IssuedAccessSession(
    sessionid: EntityId,
    rawtoken: String
  )

  private final case class IssuedRefreshSession(
    sessionid: EntityId,
    rawtoken: String
  )

  private final case class PasswordResetToken(
    token: String,
    userid: EntityId,
    email: String,
    handle: String,
    expiresat: Instant,
    usedat: Option[Instant] = None
  )

  private final case class TwoFactorChallenge(
    challengeid: String,
    userid: EntityId,
    email: String,
    handle: String,
    code: String,
    expiresat: Instant,
    consumedat: Option[Instant] = None
  )

  private final case class DebugAuthSettings(
    enabled: Boolean,
    seedaccountenabled: Boolean,
    autologinenabled: Boolean,
    loginname: String,
    email: String,
    password: String,
    status: String
  ) {
    def requiresAccount: Boolean =
      enabled && (seedaccountenabled || autologinenabled)
  }

  private final class DebugAuthWorkingSet {
    private val _settings = TrieMap.empty[String, DebugAuthSettings]
    private val _auto_login_session_id = TrieMap.empty[String, String]

    def putSettings(settings: DebugAuthSettings): Unit =
      _settings.update("default", settings)

    def settings: Option[DebugAuthSettings] =
      _settings.get("default")

    def put(sessionid: String): Unit =
      _auto_login_session_id.update("default", sessionid)

    def get: Option[String] =
      _auto_login_session_id.get("default")

    def clearSession(): Unit =
      _auto_login_session_id.clear()

    def clear(): Unit =
      _settings.clear()
      _auto_login_session_id.clear()
  }

  private val _password_reset_ttl_seconds: Int = 60 * 30
  private val _two_factor_challenge_ttl_seconds: Int = 60 * 10
  private val _password_reset_tokens = TrieMap.empty[String, PasswordResetToken]
  private val _two_factor_enrollments = TrieMap.empty[String, String]
  private val _two_factor_login_challenges = TrieMap.empty[String, TwoFactorChallenge]

  val ACCESS_SESSION_TTL_SECONDS: Int = 60 * 60 * 8
  val REFRESH_SESSION_TTL_SECONDS: Int = 60 * 60 * 24 * 14

  def normalizeDataStoreRecord(record: Record): Record =
    _normalize_record_keys(record).TAKE

  private def _bootstrap_debug_auth(
    parameters: ComponentInitializationParameters,
    workingset: DebugAuthWorkingSet
  ): Consequence[Unit] =
    for
      settings <- _debug_auth_settings(parameters)
      _ <- _require_debug_auth_operation_mode(settings, parameters)
    yield
      if (!settings.enabled) {
        workingset.clear()
      } else {
        workingset.putSettings(settings)
        if (!settings.autologinenabled)
          workingset.clearSession()
      }

  private def _require_debug_auth_operation_mode(
    settings: DebugAuthSettings,
    parameters: ComponentInitializationParameters
  ): Consequence[Unit] =
    if (!settings.enabled)
      Consequence.unit
    else
      _initialization_parameter_value(
        parameters,
        _operation_mode_key,
        RuntimeConfig.defaultOperationMode.name
      ).flatMap { mode =>
        if (OperationMode.from(mode).exists(_.allowsDebugAuth))
          Consequence.unit
        else
          Consequence.configurationInvalid("textus.debug.auth.enabled is only allowed in demo, develop, or test operation mode")
      }

  private def _debug_auth_settings(
    parameters: ComponentInitializationParameters
  ): Consequence[DebugAuthSettings] =
    for
      enabled <- _initialization_parameter_value(parameters, _debug_auth_enabled_key, false)
      seedaccountenabled <- _initialization_parameter_value(parameters, _debug_auth_seed_account_enabled_key, false)
      autologinenabled <- _initialization_parameter_value(parameters, _debug_auth_auto_login_enabled_key, false)
      loginname <- _initialization_parameter_value(parameters, _debug_auth_account_login_name_key, RuntimeConfig.DEFAULT_DEBUG_AUTH_LOGIN_NAME)
      email <- _initialization_parameter_value(parameters, _debug_auth_account_email_key, RuntimeConfig.DEFAULT_DEBUG_AUTH_EMAIL)
      password <- _initialization_parameter_value(parameters, _debug_auth_account_password_key, RuntimeConfig.DEFAULT_DEBUG_AUTH_PASSWORD)
      status <- _initialization_parameter_value(parameters, _debug_auth_account_status_key, RuntimeConfig.DEFAULT_DEBUG_AUTH_STATUS)
    yield
      DebugAuthSettings(enabled, seedaccountenabled, autologinenabled, loginname, email, password, status)

  private def _initialization_parameter_value[A](
    parameters: ComponentInitializationParameters,
    key: ComponentParameterKey[A],
    default: A
  ): Consequence[A] =
    parameters.resolve(key).map(_.value.getOrElse(default))

  private def _ensure_debug_user_account(
    settings: DebugAuthSettings
  )(using ctx: ExecutionContext): Consequence[UserAccountEntity] =
    for
      users <- _raw_user_accounts_by_login_name(settings.loginname)
      user <- users.headOption match
        case Some(existing) => Consequence.success(existing)
        case None => _create_debug_user_account(settings)
      _ <- _ensure_debug_credential(user, settings)
    yield
      user

  private def _create_debug_user_account(
    settings: DebugAuthSettings
  )(using ctx: ExecutionContext): Consequence[UserAccountEntity] =
    for
      statusname <- Consequence.success(_debug_auth_account_status(settings.status))
      status <- parseStatus(statusname)
      _ <- requireCreatableStatus(status)
      userrecord = Record.dataAuto(
        "email" -> settings.email,
        "loginName" -> settings.loginname,
        "status" -> statusname
      )
      user0 <- UserAccountCreate.createWithExecutionContextC(userrecord)(using ctx)
      user = user0.withResourceAttributes(ResourceAttributes(activationStatus = activationStatusForUserAccountStatus(status)))
      created <- EntityStore.standard().create(user)
      stored <- _load_user_account(created.id)
    yield
      stored

  private def _debug_auth_account_status(value: String): String =
    value.trim.toLowerCase(java.util.Locale.ROOT) match
      case "active" => "registered"
      case other => other

  private def _ensure_debug_credential(
    user: UserAccountEntity,
    settings: DebugAuthSettings
  )(using ctx: ExecutionContext): Consequence[Unit] =
    for
      credentials <- _raw_credentials_by_user(user.id)
      _ <- credentials.headOption match
        case Some(_) => Consequence.unit
        case None => _create_debug_credential(user, settings)
    yield
      ()

  private def _create_debug_credential(
    user: UserAccountEntity,
    settings: DebugAuthSettings
  )(using ctx: ExecutionContext): Consequence[Unit] =
    for
      credential0 <- CredentialCreate.createWithExecutionContextC(
        Record.dataAuto(
          "userAccountId" -> user.id,
          "passwordHash" -> _token_hash(settings.password)
        )
      )(using ctx)
      credential = credential0.withResourceAttributes(ResourceAttributes(activationStatus = ActivationStatus.Active))
      _ <- EntityStore.standard().create(credential)
    yield
      ()

  private def _issue_debug_auto_login_session(
    user: UserAccountEntity,
    workingset: DebugAuthWorkingSet
  )(using ctx: ExecutionContext): Consequence[Unit] =
    for
      refresh <- _issue_refresh_session_direct(
        user.id,
        None,
        Some("textus-debug-auth"),
        Some("debug auto-login"),
        None,
        None
      )
      access <- _issue_access_session_direct(
        user.id,
        None,
        Some(refresh.id),
        refresh.clientId.map(_.value),
        refresh.deviceInfo.map(_.value),
        refresh.ipAddress.map(_.value),
        refresh.userAgent.map(_.value)
      )
      _ = workingset.put(sessionIdValue(access.id))
    yield
      ()

  private def _raw_credentials_by_user(
    userid: EntityId
  )(using ctx: ExecutionContext): Consequence[Vector[CredentialEntity]] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(CredentialQuery.collectionId)
      result <- ctx.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))
      credentials <- _normalize_data_store_records(result.records.toVector).traverse(CredentialEntity.createC)
    yield
      credentials.filter(_.userAccountId == userid)

  private def _raw_credentials_by_user_and_password(
    userid: EntityId,
    hashedpassword: String
  )(using ctx: ExecutionContext): Consequence[Vector[CredentialEntity]] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(CredentialQuery.collectionId)
      result <- ctx.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))
      credentials <- _normalize_data_store_records(result.records.toVector).traverse(CredentialEntity.createC)
    yield
      credentials.filter(x => x.userAccountId == userid && x.passwordHash.value == hashedpassword)

  private def _data_store_update_record(record: Record): Record =
    Record(record.fields.map { field =>
      field.copy(key = _storage_property_name(field.key))
    })

  private def _normalize_record_keys(record: Record): Consequence[Record] = {
    val normalized = record.fields.map { field =>
      _canonical_property_name(field.key) -> field
    }
    val keys = normalized.map(_._1).distinct
    val fields = keys.map { key =>
      val candidates = normalized.collect {
        case (`key`, field) => field
      }
      val selected =
        candidates.reverse.find(f => Option(f.value).exists(_ != null)).getOrElse(candidates.last)
      selected.copy(key = key)
    }
    Consequence.success(Record(fields))
  }

  private def _canonical_property_name(name: String): String = {
    val trimmed = name.trim
    if (trimmed.isEmpty)
      trimmed
    else if (!trimmed.exists(c => c == '_' || c == '-' || c == '.' || c.isWhitespace))
      trimmed
    else {
      val parts = trimmed
        .split("[_\\-\\.\\s]+")
        .toVector
        .filter(_.nonEmpty)
        .map(_.toLowerCase(java.util.Locale.ROOT))
      parts.headOption match {
        case None => ""
        case Some(head) =>
          head + parts.tail.map { x =>
            if (x.isEmpty) x else s"${x.head.toUpper}${x.tail}"
          }.mkString
      }
    }
  }

  private def _storage_property_name(name: String): String = {
    val canonical = _canonical_property_name(name)
    val b = new StringBuilder(canonical.length + 8)
    var i = 0
    while (i < canonical.length) {
      val c = canonical.charAt(i)
      if (c.isUpper) {
        if (b.nonEmpty)
          b.append('_')
        b.append(c.toLower)
      } else {
        b.append(c)
      }
      i += 1
    }
    b.result()
  }

  def authorizeOwnerOrManagerUserAccount(
    record: Record,
    access: CmlOperationAccess
  )(using ctx: ExecutionContext): Consequence[Unit] =
    for
      userid <- _resolve_target_user_id(record, access)
      _ <- _authorize_owner_or_manager(userid)
    yield
      ()

  def authorizeOwnerOrManagerUserAccountEntity(
    record: Record,
    entityName: String
  )(using ctx: ExecutionContext): Consequence[Unit] =
    authorizeOwnerOrManagerUserAccount(
      record,
      CmlOperationAccess(
        policy = "owner_or_manager",
        resource = Some(entityName),
        target = Some("userAccountId")
      )
    )

  def authorizeUserAccountEntityOperation(
    operationName: String,
    record: Record,
    entityName: String
  )(using ctx: ExecutionContext): Consequence[Unit] =
    operationName match
      case "createUserAccount" | "updateUserStatus" | "deleteUserAccount" | "listUserAccounts" =>
        requireManagementPrivilege
      case _ =>
        authorizeOwnerOrManagerUserAccountEntity(record, entityName)

  private def _required_entity_id(
    record: Record,
    keys: Seq[String]
  ): Consequence[EntityId] =
    val normalized = normalizeDataStoreRecord(record)
    keys.iterator.map(normalized.getString).collectFirst {
      case Some(s) => summon[org.goldenport.convert.ValueReader[EntityId]].readC(s)
    }.getOrElse {
      Consequence.argumentMissingInput(keys)
    }

  private def _resolve_target_user_id(
    record: Record,
    access: CmlOperationAccess
  )(using ctx: ExecutionContext): Consequence[EntityId] =
    _required_entity_id(record, access.target.toList ++ List("userAccountId", "id")) match
      case s @ Consequence.Success(_) => s
      case _ => currentLoggedInUserId()

  private def _authorize_owner_or_manager(
    userid: EntityId
  )(using ctx: ExecutionContext): Consequence[Unit] =
    _authenticated_user_id() match
      case Consequence.Success(current) if current == userid =>
        Consequence.unit
      case _ if userid.parts.entropy == ctx.security.principal.id.value =>
        Consequence.unit
      case _ =>
        OperationAccessPolicy.authorizeSimpleEntityOwnerOrManager(
          userid,
          id => org.goldenport.cncf.entity.EntityStore.standard().load[UserAccountEntity](id).map(_.map(_.toRecord()))
        )

  private def _authenticated_user_id()(using ctx: ExecutionContext): Consequence[EntityId] =
    _current_logged_in_user_id_from_session_id()
      .orElse(_current_logged_in_user_id_from_access_token())
      .orElse(_current_logged_in_user_id_from_principal_attribute())

  private val _creatable_statuses: Set[UserAccountStatus] = Set(
    UserAccountStatus.provisional,
    UserAccountStatus.registered,
    UserAccountStatus.formal,
    UserAccountStatus.suspended
  )

  private val _authenticatable_statuses: Set[UserAccountStatus] = Set(
    UserAccountStatus.registered,
    UserAccountStatus.formal
  )

  private lazy val _transitions: Set[(String, String)] =
    new UserAccountComponent().stateMachineTransitionRules.flatMap { rule =>
      for {
        from <- rule.fromState
        to <- rule.toState
      } yield from.toLowerCase -> to.toLowerCase
    }.toSet

  def activationStatusForUserAccountStatus(
    status: UserAccountStatus
  ): ActivationStatus =
    status match
      case UserAccountStatus.provisional => ActivationStatus.Inactive
      case UserAccountStatus.registered => ActivationStatus.Active
      case UserAccountStatus.formal => ActivationStatus.Active
      case UserAccountStatus.suspended => ActivationStatus.Deactivated

  def statusUpdateFields(
    status: UserAccountStatus,
    suspensionReason: Option[String] = None
  )(using ctx: ExecutionContext): UserAccountUpdate =
    val activationstatus = activationStatusForUserAccountStatus(status)
    status match
      case UserAccountStatus.suspended =>
        UserAccountUpdate
          .Builder()
          .withStatus(status)
          .withSuspendedAt(Instant.now)
          .withSuspendedBy(UserAccountSuspendedBy(ctx.security.principal.id.value))
          .withSuspensionReason(suspensionReason.map(UserAccountSuspensionReason.apply).map(Update.set).getOrElse(Update.noop))
          .withResourceAttributes(
            ResourceAttributesUpdate(
              activationStatus = Update.set(activationstatus)
            )
          )
          .build()
      case _ =>
        UserAccountUpdate
          .Builder()
          .withStatus(status)
          .withSuspendedAt(Update.setNull)
          .withSuspendedBy(Update.setNull)
          .withSuspensionReason(Update.setNull)
          .withResourceAttributes(
            ResourceAttributesUpdate(
              activationStatus = Update.set(activationstatus)
            )
          )
          .build()

  def parseStatus(p: String): Consequence[UserAccountStatus] =
    UserAccountStatus.from(p).map(Consequence.success).getOrElse(
      Consequence.valueInvalid(s"Invalid user-account status: $p")
    )

  def requireCreatableStatus(p: UserAccountStatus): Consequence[Unit] =
    if (_creatable_statuses.contains(p))
      Consequence.unit
    else
      Consequence.stateConflict(s"Status ${p.value} is not allowed for account creation.")

  def requireAuthenticatable(p: UserAccountStatus): Consequence[Unit] =
    if (isAuthenticatable(p))
      Consequence.unit
    else
      Consequence.securityPermissionDenied(s"Status ${p.value} cannot authenticate.")

  def isAuthenticatable(p: UserAccountStatus): Boolean =
    _authenticatable_statuses.contains(p)

  def requireAuthenticatable(user: UserAccountEntity): Consequence[Unit] =
    requireAuthenticatable(user.status).flatMap { _ =>
      if (user.lifecycleAttributes.aliveness.isOperational)
        Consequence.unit
      else
        Consequence.securityPermissionDenied("User account is not active.")
    }

  def requireTransition(current: UserAccountStatus, target: UserAccountStatus): Consequence[Unit] =
    if (current == target)
      Consequence.unit
    else if (_transitions.contains(current.value.toLowerCase -> target.value.toLowerCase))
      Consequence.unit
    else
      Consequence.stateConflict(s"Status transition ${current.value} -> ${target.value} is not allowed.")

  def requirePromotionProofToken(token: String): Consequence[Unit] =
    if (token.trim.nonEmpty)
      Consequence.unit
    else
      Consequence.argumentInvalid("Promotion proof token must not be empty.")

  def requireEmailVerificationPending(user: Record): Consequence[Unit] =
    val normalized = normalizeDataStoreRecord(user)
    normalized.getString("emailVerifiedAt") match
      case Some(v) if v.trim.nonEmpty => Consequence.stateConflict("Current account email is already verified.")
      case _ => Consequence.unit

  def requirePhoneVerificationPending(
    user: Record,
    requestedPhoneNumber: String
  ): Consequence[Unit] =
    val normalized = normalizeDataStoreRecord(user)
    normalized.getString("phoneNumber") match
      case None | Some("") =>
        Consequence.stateConflict("Current account does not have an SMS contact to verify.")
      case Some(phone) if phone != requestedPhoneNumber =>
        Consequence.argumentInvalid(s"Requested phone number does not match the current account SMS contact: $requestedPhoneNumber")
      case Some(_) =>
        normalized.getString("phoneVerifiedAt") match
          case Some(v) if v.trim.nonEmpty => Consequence.stateConflict("Current account phone number is already verified.")
          case _ => Consequence.unit

  def requireEmailAvailable(
    email: String,
    users: Vector[UserAccountEntity]
  ): Consequence[Unit] =
    if (users.isEmpty)
      Consequence.unit
    else
      Consequence.stateConflict(s"User account email is already registered: $email")

  def requireLoginNameAvailable(
    loginName: String,
    users: Vector[UserAccountEntity]
  ): Consequence[Unit] =
    if (users.isEmpty)
      Consequence.unit
    else
      Consequence.stateConflict(s"User account loginName is already registered: $loginName")

  def requireLoggedIn(id: EntityId)(using ctx: ExecutionContext): Consequence[Unit] =
    val subject = SecuritySubject.current
    if (subject.isAuthenticated && id.parts.entropy == subject.subjectId)
      Consequence.unit
    else
      currentLoggedInUserId(id).map(_ => ())

  def requireManagementPrivilege(using ctx: ExecutionContext): Consequence[Unit] =
    OperationAccessPolicy.authorizeManagerOnly()

  def currentLoggedInUserId()(using ctx: ExecutionContext): Consequence[EntityId] =
    _current_logged_in_user_id_from_session_id()
      .orElse(_current_logged_in_user_id_from_access_token())
      .orElse(_current_logged_in_user_id_from_principal_attribute())
      .orElse(LoginWorkingSet._current_user_id())

  def currentLoggedInUserId(id: EntityId)(using ctx: ExecutionContext): Consequence[EntityId] =
    currentLoggedInUserId().flatMap { current =>
      if (current == id)
        Consequence.success(id)
      else
        Consequence.securityPermissionDenied(s"Current authenticated user does not match target user account: ${id.print}")
    }

  def generateToken(purpose: String)(using ctx: ExecutionContext): String =
    _secure_opaque_id(purpose)

  def generateSessionEntityId(collectionId: EntityCollectionId)(using ctx: ExecutionContext): EntityId =
    val entropy = _session_id_entropy(collectionId)
    if (collectionId == AccessSessionQuery.collectionId || collectionId == RefreshSessionQuery.collectionId)
      // Public session IDs are entropy-only; keep their persisted EntityId
      // timestamp canonical so the lookup path can reconstruct the identity.
      EntityId(
        collectionId.major,
        collectionId.minor,
        collectionId,
        timestamp = Some(Instant.EPOCH),
        entropy = Some(entropy)
      )
    else
      EntityId(
        collectionId.major,
        collectionId.minor,
        collectionId,
        entropy = Some(entropy)
      )

  private val SECURE_OPAQUE_ID_HEX_LENGTH = 32

  private def _secure_opaque_id(purpose: String)(using ctx: ExecutionContext): String =
    val id = ctx.idGeneration.opaqueId(purpose)
    require(
      id.matches(s"[0-9a-f]{$SECURE_OPAQUE_ID_HEX_LENGTH}"),
      s"IdGenerationContext must produce exactly 128 bits of lowercase hexadecimal entropy for $purpose"
    )
    id

  private def _session_id_entropy(collectionid: EntityCollectionId)(using ctx: ExecutionContext): String =
    val entropy = _secure_opaque_id(_session_entity_id_purpose(collectionid))
    require(
      entropy.length <= SessionId.LENGTH_MAX,
      s"SessionId entropy exceeds the public SessionId maximum: ${entropy.length}"
    )
    entropy

  private def _session_entity_id_purpose(collectionid: EntityCollectionId): String =
    if (collectionid == AccessSessionQuery.collectionId)
      "user-account.access-session-id"
    else if (collectionid == RefreshSessionQuery.collectionId)
      "user-account.refresh-session-id"
    else
      "user-account.session-id"

  private def _current_logged_in_user_id_from_session_id()(using ctx: ExecutionContext): Consequence[EntityId] =
    ctx.security.session.flatMap(_.sessionId).filter(_.trim.nonEmpty) match
      case Some(sessionid) =>
        _restore_access_session_by_id(sessionid).map(_.userAccountId)
      case None =>
        Consequence.securityAuthenticationRequired("No session id is available in security context.")

  private def _current_logged_in_user_id_from_access_token()(using ctx: ExecutionContext): Consequence[EntityId] =
    ctx.security.principal.attributes.get("accessToken")
      .filter(_.trim.nonEmpty) match
      case Some(token) =>
        _active_access_session_by_token(token).map(_.userAccountId)
      case None =>
        Consequence.securityAuthenticationRequired("No access token is available in security context.")

  private def _current_logged_in_user_id_from_principal_attribute()(using ctx: ExecutionContext): Consequence[EntityId] =
    List("userAccountId", "authorAccountId").view
      .flatMap(key => ctx.security.principal.attributes.get(key).filter(_.trim.nonEmpty))
      .headOption match
        case Some(value) => _principal_entity_id(value)
        case None => Consequence.securityAuthenticationRequired("No user account id is available in security context.")

  private def _principal_entity_id(value: String): Consequence[EntityId] =
    EntityId.parse(value).orElse {
      value.split("-entity-", 2).toList match
        case majorminor :: rest :: Nil =>
          val major = majorminor.takeWhile(_ != '-')
          val minor = majorminor.drop(major.length + 1)
          val tail = rest.split("-", 4).toList
          tail match
            case collection :: timestamp :: entropy :: _ =>
              Consequence.success(EntityId(
                major,
                minor,
                EntityCollectionId(major, minor, collection),
                scala.util.Try(java.time.Instant.ofEpochMilli(timestamp.toLong)).toOption,
                Some(entropy)
              ))
            case _ =>
              Consequence.valueFormatError(s"Invalid EntityId value: $value")
        case _ =>
          Consequence.valueFormatError(s"Invalid EntityId value: $value")
    }

  private def _active_access_session_by_token(
    token: String
  )(using ctx: ExecutionContext): Consequence[AccessSessionEntity] =
    val hashed = _token_hash(token)
    _raw_access_sessions_by_token_hash(hashed).flatMap { sessions =>
      sessions.find(_is_active_access_session) match
        case Some(session) => Consequence.success(session)
        case None => Consequence.securityAuthenticationRequired("No active access session matches the current access token.")
    }

  private def _raw_access_sessions_by_token_hash(
    hashedtoken: String
  )(using ctx: ExecutionContext): Consequence[Vector[AccessSessionEntity]] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId)
      result <- ctx.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))
      sessions <- _normalize_data_store_records(result.records.toVector).traverse(AccessSessionEntity.createC)
    yield
      sessions.filter(_.tokenHash.value == hashedtoken)

  private def _is_active_access_session(session: AccessSessionEntity): Boolean =
    session.revokedAt.isEmpty && !_is_expired(session.expiresAt)

  private def _is_revoked_access_session(session: AccessSessionEntity): Boolean =
    session.revokedAt.nonEmpty

  def isActiveRefreshSession(session: RefreshSessionEntity): Boolean =
    session.revokedAt.isEmpty && session.rotatedAt.isEmpty && !_is_expired(session.expiresAt)

  private def _is_reused_refresh_session(session: RefreshSessionEntity): Boolean =
    !_is_expired(session.expiresAt) && session.rotatedAt.nonEmpty

  private def _is_expired(expiresat: Instant): Boolean =
    expiresat.isBefore(Instant.now)

  private def _token_hash(token: String): String =
    val digest = MessageDigest.getInstance("SHA-256")
    val bytes = digest.digest(token.getBytes(StandardCharsets.UTF_8))
    bytes.map(b => f"${b & 0xff}%02x").mkString

  def userAccountAuthenticationProvider(component: Component): AuthenticationProvider =
    val profile = AuthenticationProfile
      .resolve(component.initializationParameters)
      .toOption
      .getOrElse(AuthenticationProfile())
    new UserAccountAuthenticationProvider(component, new DebugAuthWorkingSet(), profile)

  private def _user_account_authentication_provider(
    component: Component,
    workingset: DebugAuthWorkingSet,
    profile: AuthenticationProfile,
    adapters: Vector[FederatedAuthenticationAdapter]
  ): AuthenticationProvider =
    new UserAccountAuthenticationProvider(component, workingset, profile, adapters)

  private def _federated_authenticate(
    request: AuthenticationRequest,
    profile: AuthenticationProfile,
    adapters: Vector[FederatedAuthenticationAdapter]
  )(using ctx: ExecutionContext): Consequence[Option[AuthenticationResult]] =
    for
      provider <- request.federationProvider
        .map(Consequence.success)
        .getOrElse(Consequence.securityAuthenticationRequired("Federated authentication requires an explicit provider."))
      _ <- if (profile.federationEnabled)
        Consequence.unit
      else
        Consequence.securityAuthenticationRequired("Federated authentication is disabled by the active auth profile.")
      _ <- if (profile.permitsFederatedProvider(provider))
        Consequence.unit
      else
        Consequence.securityAuthenticationRequired("The requested federated provider is not enabled by the active auth profile.")
      adapter <- adapters.find(x => AuthenticationProfile.normalizeProvider(x.provider) == AuthenticationProfile.normalizeProvider(provider))
        .map(Consequence.success)
        .getOrElse(Consequence.securityAuthenticationRequired("The requested federated provider has no registered adapter."))
      identity <- adapter.authenticate(request)
      result <- authenticateFederatedIdentity(identity)
    yield
      Some(result)

  private def _issue_password_reset_token(
    userid: EntityId,
    email: String,
    handle: String
  )(using ctx: ExecutionContext): Consequence[PasswordResetToken] =
    val token = generateToken("user-account.password-reset-token")
    val issued = PasswordResetToken(
      token = token,
      userid = userid,
      email = email,
      handle = handle,
      expiresat = Instant.now.plusSeconds(_password_reset_ttl_seconds.toLong)
    )
    _password_reset_tokens.update(token, issued)
    Consequence.success(issued)

  private def _consume_password_reset_token(token: String): Consequence[PasswordResetToken] =
    _password_reset_tokens.get(token) match
      case Some(current) if current.usedat.isEmpty && current.expiresat.isAfter(Instant.now) =>
        val consumed = current.copy(usedat = Some(Instant.now))
        _password_reset_tokens.update(token, consumed)
        Consequence.success(consumed)
      case Some(_) =>
        Consequence.securityPermissionDenied("invalid password reset token")
      case None =>
        Consequence.securityPermissionDenied("invalid password reset token")

  private def _enroll_two_factor(
    userid: EntityId,
    email: String,
    handle: String
  ): Consequence[Unit] =
    _two_factor_enrollments.update(userid.print, s"$email::$handle")
    Consequence.unit

  def isTwoFactorEnrolled(userId: EntityId): Boolean =
    _two_factor_enrollments.contains(userId.print)

  private def _issue_two_factor_login_challenge(
    userid: EntityId,
    email: String,
    handle: String
  )(using ctx: ExecutionContext): Consequence[TwoFactorChallenge] =
    val challenge = TwoFactorChallenge(
      challengeid = _secure_opaque_id("user-account.two-factor-login-challenge"),
      userid = userid,
      email = email,
      handle = handle,
      code = _verification_code(),
      expiresat = Instant.now.plusSeconds(_two_factor_challenge_ttl_seconds.toLong)
    )
    _two_factor_login_challenges.update(challenge.challengeid, challenge)
    Consequence.success(challenge)

  private def _verify_two_factor_login_challenge(
    challengeid: String,
    code: String
  ): Consequence[TwoFactorChallenge] =
    _two_factor_login_challenges.get(challengeid) match
      case Some(challenge) if challenge.consumedat.isEmpty && challenge.expiresat.isAfter(Instant.now) && challenge.code == code =>
        val consumed = challenge.copy(consumedat = Some(Instant.now))
        _two_factor_login_challenges.update(challengeid, consumed)
        Consequence.success(consumed)
      case Some(_) =>
        Consequence.securityPermissionDenied("invalid two-factor challenge")
      case None =>
        Consequence.securityPermissionDenied("invalid two-factor challenge")

  def resetEphemeralSecurityStateForTest(): Unit =
    _password_reset_tokens.clear()
    _two_factor_enrollments.clear()
    _two_factor_login_challenges.clear()

  private final class UserAccountAuthenticationProvider(
    component: Component,
    workingset: DebugAuthWorkingSet,
    profile: AuthenticationProfile = AuthenticationProfile(),
    adapters: Vector[FederatedAuthenticationAdapter] = Vector.empty
  ) extends AuthenticationProvider {
    val name: String = "textus-user-account"

    def authenticate(request: AuthenticationRequest)(using ctx: ExecutionContext): Consequence[Option[AuthenticationResult]] =
      _with_component_application_datastore(component) {
        _request_session_id(request) match
          case Some(sessionid) =>
            _optional_session_authenticate(sessionid)
          case None =>
            request.accessToken match
              case Some(token) =>
                authenticateAccessToken(token).map(Some(_))
              case None =>
                request.refreshToken match
                  case Some(token) => authenticateRefreshToken(token).map(Some(_))
                  case None if request.hasFederationCallbackMaterial =>
                    _federated_authenticate(request, profile, adapters)
                  case None => _debug_auto_login_authenticate(workingset)
      }

    override def login(request: AuthenticationRequest)(using ctx: ExecutionContext): Consequence[Option[AuthenticationResult]] =
      _with_component_application_datastore(component) {
        if (request.hasFederationCallbackMaterial)
          _federated_authenticate(request, profile, adapters)
        else if (profile.localPasswordEnabled)
          _local_login_via_authentication_provider(component, request, workingset)
        else
          Consequence.securityAuthenticationRequired("Local password authentication is disabled by the active auth profile.")
      }

    override def logout(request: AuthenticationRequest)(using ctx: ExecutionContext): Consequence[Option[SessionContext]] =
      _with_component_application_datastore(component) {
        _request_session_id(request) match
          case Some(sessionid) =>
            _optional_session_logout(sessionid)
          case None =>
            Consequence.success(None)
      }

    override def currentSession(request: AuthenticationRequest)(using ctx: ExecutionContext): Consequence[Option[AuthenticationResult]] =
      _with_component_application_datastore(component) {
        _request_session_id(request) match
          case Some(sessionid) =>
            _optional_session_authenticate(sessionid).flatMap {
              case Some(result) => Consequence.success(Some(result))
              case None => _debug_auto_login_authenticate(workingset)
            }
          case None =>
            authenticate(request)
      }
  }

  private def _with_component_application_datastore[A](
    component: Component
  )(body: => Consequence[A])(using ctx: ExecutionContext): Consequence[A] = {
    val space = ctx.dataStoreSpace
    val binding = space.captureBinding()
    try {
      space.bindApplicationDataStore(
        ComponentDataStore.Environment(
          ctx.resolvedParameters,
          component.subsystem.map(_.configuration)
        ),
        component.core.name,
        "application"
      )
      body
    } finally {
      space.restoreBinding(binding)
    }
  }

  private def _optional_session_authenticate(
    sessionid: String
  )(using ctx: ExecutionContext): Consequence[Option[AuthenticationResult]] =
    authenticateSessionId(sessionid) match
      case Consequence.Success(result) =>
        Consequence.success(Some(result))
      case m: Consequence.Failure[?] if _is_missing_or_invalid_session(m) =>
        Consequence.success(None)
      case m: Consequence.Failure[?] =>
        m.asInstanceOf[Consequence[Option[AuthenticationResult]]]

  private def _debug_auto_login_authenticate(
    workingset: DebugAuthWorkingSet
  )(using ctx: ExecutionContext): Consequence[Option[AuthenticationResult]] =
    workingset.get match
      case Some(sessionid) =>
        _optional_session_authenticate(sessionid).flatMap {
          case Some(result) => Consequence.success(Some(result))
          case None => _debug_auto_login_from_settings(workingset)
        }
      case None => _debug_auto_login_from_settings(workingset)

  private def _debug_auto_login_from_settings(
    workingset: DebugAuthWorkingSet
  )(using ctx: ExecutionContext): Consequence[Option[AuthenticationResult]] =
    workingset.settings match
      case Some(settings) if settings.enabled && settings.autologinenabled =>
        for
          user <- _ensure_debug_user_account(settings)
          _ <- _issue_debug_auto_login_session(user, workingset)
          result <- workingset.get match
            case Some(sessionid) => _optional_session_authenticate(sessionid)
            case None => Consequence.configurationInvalid("debug auto-login session was not issued")
        yield
          result
      case _ =>
        Consequence.success(None)

  private def _optional_session_logout(
    sessionid: String
  )(using ctx: ExecutionContext): Consequence[Option[SessionContext]] =
    logoutSessionId(sessionid) match
      case Consequence.Success(result) =>
        Consequence.success(Some(result))
      case m: Consequence.Failure[?] if _is_missing_or_invalid_session(m) =>
        Consequence.success(None)
      case m: Consequence.Failure[?] =>
        m.asInstanceOf[Consequence[Option[SessionContext]]]

  private def _is_missing_or_invalid_session(
    m: Consequence.Failure[?]
  ): Boolean = {
    val shown = m.conclusion.show
    shown.contains("Entity.NotFound[") ||
    shown.contains("entity.not-found[") ||
    shown.contains("Access session not found") ||
    shown.contains("Refresh session not found") ||
    shown.contains("invalid session") ||
    shown.contains("Invalid UniversalId format") ||
    shown.contains("Invalid canonical access session id: expected exactly 32 lowercase hexadecimal characters")
  }

  private def _local_login_via_authentication_provider(
    component: Component,
    request: AuthenticationRequest,
    workingset: DebugAuthWorkingSet
  )(using ctx: ExecutionContext): Consequence[Option[AuthenticationResult]] =
    for
      _ <- _ensure_debug_account_for_login(workingset)
      identifier <- _required_login_identifier(request)
      password <- _required_login_password(request)
      email <- _resolve_login_email(identifier)
      response <- _execute_request(
        component,
        _anonymous_execution_context(ctx),
        Request.ofService(
          "User",
          "login",
          properties = List(
            Property("email", email, None),
            Property("password", password, None)
          )
        )
      )
      result <- _local_login_result(response)
    yield
      Some(result)

  private def _ensure_debug_account_for_login(
    workingset: DebugAuthWorkingSet
  )(using ctx: ExecutionContext): Consequence[Unit] =
    workingset.settings match
      case Some(settings) if settings.enabled && settings.requiresAccount =>
        _ensure_debug_user_account(settings).map(_ => ())
      case _ =>
        Consequence.unit

  private def _anonymous_execution_context(
    ctx: ExecutionContext
  ): ExecutionContext =
    ExecutionContext.withSecurityContext(
      ctx,
      SecurityContext(
        principal = new Principal {
          val id: PrincipalId = SecurityContext.Privilege.Anonymous.principalId
          val attributes: Map[String, String] = SecurityContext.Privilege.Anonymous.attributes
        },
        capabilities = SecurityContext.Privilege.Anonymous.capabilities,
        level = SecurityContext.Privilege.Anonymous.level,
        subjectKind = SecurityContext.Privilege.Anonymous.subjectKind
      )
    )

  private def _request_session_id(
    request: AuthenticationRequest
  ): Option[String] =
    request.sessionId

  private def _required_login_identifier(
    request: AuthenticationRequest
  ): Consequence[String] =
    Vector("email", "username", "loginName")
      .iterator
      .flatMap(request.attribute)
      .collectFirst {
        case value if value.trim.nonEmpty => value.trim
      }
      .map(Consequence.success)
      .getOrElse(Consequence.argumentMissingInput("login identifier"))

  private def _required_login_password(
    request: AuthenticationRequest
  ): Consequence[String] =
    request.attribute("password")
      .filter(_.trim.nonEmpty)
      .map(_.trim)
      .map(Consequence.success)
      .getOrElse(Consequence.argumentMissingInput("password"))

  private def _resolve_login_email(
    identifier: String
  )(using ctx: ExecutionContext): Consequence[String] =
    if (identifier.contains("@"))
      Consequence.success(identifier)
    else
      _raw_user_accounts_by_login_name(identifier).map {
        _.headOption.map(_.email.value).getOrElse(identifier)
      }

  private def _local_login_result(
    response: OperationResponse
  )(using ctx: ExecutionContext): Consequence[AuthenticationResult] =
    response match
      case RecordResponse(record) =>
        record.getString("accessSessionId") match
          case Some(sessionid) if sessionid.trim.nonEmpty =>
            authenticateSessionId(sessionid.trim)
          case _ if record.getString("challengeId").nonEmpty =>
            Consequence.securityPermissionDenied("two-factor challenge required")
          case _ =>
            Consequence.operationInvalid("login", "textus-user-account login did not return accessSessionId")
      case other =>
        Consequence.operationInvalid("login", s"textus-user-account login returned unexpected response: ${other.getClass.getSimpleName}")

  private def _execute_request(
    component: Component,
    ctx: ExecutionContext,
    request: Request
  ): Consequence[OperationResponse] =
    component.logic.makeOperationRequest(request).flatMap {
      case action: org.goldenport.cncf.action.Action =>
        val call = component.logic.createActionCall(action, ctx)
        component.actionEngine.execute(call)
      case other =>
        Consequence.operationInvalid("request", s"request did not resolve to action: $other")
    }

  def authenticateSessionId(
    sessionId: String
  )(using ctx: ExecutionContext): Consequence[AuthenticationResult] =
    for
      session <- _restore_access_session_by_id(sessionId)
      user <- _load_user_account(session.userAccountId)
      _ <- requireAuthenticatable(user)
    yield
      _authentication_result(user, session)

  def logoutSessionId(
    sessionId: String
  )(using ctx: ExecutionContext): Consequence[SessionContext] =
    for
      session <- _load_access_session_by_id(sessionId)
      _ <- if (_is_revoked_access_session(session))
        Consequence.securityAuthenticationRequired("invalid session")
      else
        Consequence.unit
      _ <- _revoke_access_session_direct(session.id)
      _ <- _revoke_linked_refresh_session(session)
    yield
      SessionContext(sessionId = Some(ComponentFactory.sessionIdValue(session.id)), tokenId = Some(ComponentFactory.sessionIdValue(session.id)), tokenKind = Some("access"))

  private def _restore_access_session_by_id(
    sessionid: String
  )(using ctx: ExecutionContext): Consequence[AccessSessionEntity] =
    for
      session <- _load_access_session_by_id(sessionid)
      restored <-
        if (_is_active_access_session(session))
          _touch_access_session(session.id).map(_ => session.copy(lastAccessedAt = Some(Instant.now)))
        else if (_is_revoked_access_session(session))
          Consequence.securityAuthenticationRequired("invalid session")
        else
          _rotate_internal_session_state(session)
    yield
      restored

  private def _rotate_internal_session_state(
    session: AccessSessionEntity
  )(using ctx: ExecutionContext): Consequence[AccessSessionEntity] =
    session.refreshSessionId match
      case Some(refreshidtext) =>
        for
          refreshid <- EntityId.parse(refreshidtext.value)
          refresh <- _load_refresh_session(refreshid)
          _ <- if (isActiveRefreshSession(refresh)) Consequence.unit else Consequence.securityAuthenticationRequired("invalid session")
          successor <- _issue_refresh_session_direct(
            refresh.userAccountId,
            None,
            refresh.clientId.map(_.value),
            refresh.deviceInfo.map(_.value),
            refresh.ipAddress.map(_.value),
            refresh.userAgent.map(_.value),
            predecessor = Some(refresh.id)
          )
          now = Instant.now
          _ <- _update_refresh_session_fields_direct(
            refresh.id,
            Record.dataAuto(
              "revokedAt" -> now.toString,
              "rotatedAt" -> now.toString,
              "successorSessionId" -> successor.id.print
            )
          )
          _ <- _update_access_session_fields_direct(
            session.id,
            Record.dataAuto(
              "refreshSessionId" -> successor.id.print,
              "tokenHash" -> _token_hash(generateToken("user-account.access-session-token")),
              "issuedAt" -> now.toString,
              "expiresAt" -> now.plusSeconds(ACCESS_SESSION_TTL_SECONDS.toLong).toString,
              "lastAccessedAt" -> now.toString,
              "clientId" -> refresh.clientId,
              "deviceInfo" -> refresh.deviceInfo,
              "ipAddress" -> refresh.ipAddress,
              "userAgent" -> refresh.userAgent
            )
          )
          restored <- _load_access_session(session.id)
        yield
          restored
      case None =>
        Consequence.securityAuthenticationRequired("invalid session")

  private def _load_access_session_by_id(
    sessionid: String
  )(using ctx: ExecutionContext): Consequence[AccessSessionEntity] =
    EntityId.parse(sessionid).flatMap(_load_access_session_from_persisted).orElse(
      _canonical_access_session_entity_id(sessionid).flatMap(_load_access_session_from_persisted)
    )

  /**
   * Canonical public session IDs are entropy-only values. Historical clients
   * may still send the complete EntityId, which is accepted by the first
   * branch of `_load_access_session_by_id` before SessionId validation.
   */
  private def _canonical_access_session_entity_id(sessionid: String): Consequence[EntityId] =
    SessionId.create(sessionid).flatMap { canonicalid =>
      if (canonicalid.value.matches("[0-9a-f]{32}"))
        val collectionid = AccessSessionQuery.collectionId
        Consequence.success(
          EntityId(
            collectionid.major,
            collectionid.minor,
            collectionid,
            timestamp = Some(Instant.EPOCH),
            entropy = Some(canonicalid.value)
          )
        )
      else
        Consequence.valueFormatError(
          "Invalid canonical access session id: expected exactly 32 lowercase hexadecimal characters"
        )
    }

  private def _load_access_session(
    sessionid: EntityId
  )(using ctx: ExecutionContext): Consequence[AccessSessionEntity] =
    EntityStore.standard().load[AccessSessionEntity](sessionid).flatMap {
      case Some(session) => Consequence.success(session)
      case None => Consequence.entityNotFound(s"Access session not found: ${sessionid.print}")
    }.orElse(_load_access_session_from_raw(sessionid))

  private def _load_access_session_from_persisted(
    sessionid: EntityId
  )(using ctx: ExecutionContext): Consequence[AccessSessionEntity] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId)
      ds <- ctx.dataStoreSpace.dataStore(cid)
      recordoption <- ds.load(
        cid,
        org.goldenport.cncf.datastore.DataStore.EntryId(sessionid)
      )
      record <- recordoption match
        case Some(x) => Consequence.success(_normalize_data_store_record(x))
        case None => Consequence.entityNotFound(s"Access session not found: ${sessionid.print}")
      session <- AccessSessionEntity.createC(record)
    yield
      session

  private def _load_refresh_session(
    sessionid: EntityId
  )(using ctx: ExecutionContext): Consequence[RefreshSessionEntity] =
    EntityStore.standard().load[RefreshSessionEntity](sessionid).flatMap {
      case Some(session) => Consequence.success(session)
      case None => Consequence.entityNotFound(s"Refresh session not found: ${sessionid.print}")
    }.orElse(_load_refresh_session_from_raw(sessionid))

  private def _load_access_session_from_raw(
    sessionid: EntityId
  )(using ctx: ExecutionContext): Consequence[AccessSessionEntity] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId)
      result <- ctx.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))
      record <- Consequence.successOrEntityNotFound(
        _normalize_data_store_records(result.records.toVector).find(_record_entity_id_matches(_, sessionid))
      )(sessionid)
      session <- AccessSessionEntity.createC(record)
    yield
      session

  private def _load_refresh_session_from_raw(
    sessionid: EntityId
  )(using ctx: ExecutionContext): Consequence[RefreshSessionEntity] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(RefreshSessionQuery.collectionId)
      result <- ctx.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))
      record <- Consequence.successOrEntityNotFound(
        _normalize_data_store_records(result.records.toVector).find(_record_entity_id_matches(_, sessionid))
      )(sessionid)
      session <- RefreshSessionEntity.createC(record)
    yield
      session

  private def _issue_access_session_direct(
    userid: EntityId,
    requestedtoken: Option[String],
    refreshsessionid: Option[EntityId],
    clientid: Option[String],
    deviceinfo: Option[String],
    ipaddress: Option[String],
    useragent: Option[String]
  )(using ctx: ExecutionContext): Consequence[AccessSessionEntity] =
    for
      now <- Consequence.success(Instant.now)
      rawtoken <- Consequence.success(requestedtoken.filter(_.trim.nonEmpty).getOrElse(generateToken("user-account.access-session-token")))
      sessionrecord = Record.dataAuto(
        "id" -> generateSessionEntityId(AccessSessionQuery.collectionId).print,
        "userAccountId" -> userid,
        "refreshSessionId" -> refreshsessionid.map(_.print),
        "tokenHash" -> _token_hash(rawtoken),
        "issuedAt" -> now.toString,
        "expiresAt" -> now.plusSeconds(ACCESS_SESSION_TTL_SECONDS.toLong).toString,
        "lastAccessedAt" -> now.toString,
        "clientId" -> clientid,
        "deviceInfo" -> deviceinfo,
        "ipAddress" -> ipaddress,
        "userAgent" -> useragent
      )
      session0 <- AccessSessionCreate.createC(sessionrecord)
      session = session0.withResourceAttributes(ResourceAttributes(activationStatus = ActivationStatus.Active))
      created <- EntityStore.standard().create(session)
      stored <- _load_access_session(created.id)
    yield
      stored

  private def _issue_refresh_session_direct(
    userid: EntityId,
    requestedtoken: Option[String],
    clientid: Option[String],
    deviceinfo: Option[String],
    ipaddress: Option[String],
    useragent: Option[String],
    predecessor: Option[EntityId] = None
  )(using ctx: ExecutionContext): Consequence[RefreshSessionEntity] =
    for
      now <- Consequence.success(Instant.now)
      rawtoken <- Consequence.success(requestedtoken.filter(_.trim.nonEmpty).getOrElse(generateToken("user-account.refresh-session-token")))
      sessionrecord = Record.dataAuto(
        "id" -> generateSessionEntityId(RefreshSessionQuery.collectionId).print,
        "userAccountId" -> userid,
        "tokenHash" -> _token_hash(rawtoken),
        "issuedAt" -> now.toString,
        "expiresAt" -> now.plusSeconds(REFRESH_SESSION_TTL_SECONDS.toLong).toString,
        "clientId" -> clientid,
        "deviceInfo" -> deviceinfo,
        "ipAddress" -> ipaddress,
        "userAgent" -> useragent
      )
      session0 <- RefreshSessionCreate.createC(sessionrecord)
      session = session0.withResourceAttributes(ResourceAttributes(activationStatus = ActivationStatus.Active))
      created <- EntityStore.standard().create(session)
      _ <- predecessor match
        case Some(previousid) =>
          _update_refresh_session_fields_direct(
            previousid,
            Record.dataAuto("successorSessionId" -> created.id.print)
          )
        case None =>
          Consequence.unit
      stored <- _load_refresh_session(created.id)
    yield
      stored

  private def _touch_access_session(
    sessionid: EntityId
  )(using ctx: ExecutionContext): Consequence[Unit] =
    _update_access_session_fields_direct(
      sessionid,
      Record.dataAuto("lastAccessedAt" -> Instant.now)
    )

  private def _revoke_access_session_direct(
    sessionid: EntityId
  )(using ctx: ExecutionContext): Consequence[Unit] =
    _update_access_session_fields_direct(
      sessionid,
      Record.dataAuto(
        "revokedAt" -> Instant.now,
        "lastAccessedAt" -> Instant.now
      )
    )

  private def _revoke_refresh_session_direct(
    sessionid: EntityId
  )(using ctx: ExecutionContext): Consequence[Unit] =
    _update_refresh_session_fields_direct(
      sessionid,
      Record.dataAuto("revokedAt" -> Instant.now)
    )

  private def _revoke_linked_refresh_session(
    accesssession: AccessSessionEntity
  )(using ctx: ExecutionContext): Consequence[Unit] =
    accesssession.refreshSessionId match
      case Some(refreshidtext) =>
        for
          refreshid <- EntityId.parse(refreshidtext.value)
          _ <- _revoke_refresh_session_direct(refreshid)
        yield
          ()
      case None =>
        Consequence.unit

  private def _update_refresh_session_fields_direct(
    sessionid: EntityId,
    changes: Record
  )(using ctx: ExecutionContext): Consequence[Unit] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(RefreshSessionQuery.collectionId)
      ds <- ctx.dataStoreSpace.dataStore(cid)
      _ <- ds.update(
        cid,
        org.goldenport.cncf.datastore.DataStore.EntryId(sessionid),
        _data_store_update_record(changes)
      )
    yield
      ()

  private def _update_access_session_fields_direct(
    sessionid: EntityId,
    changes: Record
  )(using ctx: ExecutionContext): Consequence[Unit] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId)
      ds <- ctx.dataStoreSpace.dataStore(cid)
      _ <- ds.update(
        cid,
        org.goldenport.cncf.datastore.DataStore.EntryId(sessionid),
        _data_store_update_record(changes)
      )
    yield
      ()

  private def _raw_user_accounts_by_login_name(
    loginname: String
  )(using ctx: ExecutionContext): Consequence[Vector[UserAccountEntity]] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(UserAccountQuery.collectionId)
      result <- ctx.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))
      users <- _normalize_data_store_records(result.records.toVector).traverse(UserAccountEntity.createC)
    yield
      users.filter(_.loginName.exists(_.value == loginname))

  /**
   * Creates one explicit link between an internal account and a stable foreign
   * subject. This is an account-management primitive, not an authentication
   * operation: callers must apply their linking policy before invoking it.
   */
  def linkFederatedIdentity(
    userId: EntityId,
    identity: VerifiedFederatedIdentity
  )(using ctx: ExecutionContext): Consequence[FederatedIdentityEntity] =
    for
      _ <- _load_user_account(userId)
      existing <- _raw_federated_identities(identity)
      _ <- if (existing.isEmpty)
        Consequence.unit
      else
        Consequence.stateConflict(s"Federated identity is already linked: ${identity.provider}")
      link0 <- FederatedIdentityCreate.createWithExecutionContextC(
        Record.dataAuto(
          "userAccountId" -> userId,
          "provider" -> UserAccountFederationProvider(identity.provider),
          "externalSubject" -> UserAccountExternalSubjectId(identity.externalSubject),
          "linkedAt" -> Instant.now
        )
      )
      link = link0.withResourceAttributes(ResourceAttributes(activationStatus = ActivationStatus.Active))
      created <- EntityStore.standard().create(link)
      stored <- _load_federated_identity(created.id)
    yield
      stored

  /**
   * Resolves a provider-verified identity only through an explicit, active
   * link and issues the standard internal session pair. Raw provider material
   * is intentionally absent from this API.
   */
  def authenticateFederatedIdentity(
    identity: VerifiedFederatedIdentity
  )(using ctx: ExecutionContext): Consequence[AuthenticationResult] =
    for
      link <- _active_federated_identity(identity)
      user <- _load_user_account(link.userAccountId)
      _ <- requireAuthenticatable(user)
      refresh <- _issue_refresh_session_direct(
        user.id,
        None,
        None,
        None,
        None,
        None
      )
      access <- _issue_access_session_direct(
        user.id,
        None,
        Some(refresh.id),
        refresh.clientId.map(_.value),
        refresh.deviceInfo.map(_.value),
        refresh.ipAddress.map(_.value),
        refresh.userAgent.map(_.value)
      )
      _ <- _touch_federated_identity(link.id, identity.authenticatedAt)
      result = _authentication_result(user, access)
    yield
      result.copy(
        attributes = result.attributes ++ Map(
          "authenticationMethod" -> "federated",
          "federationProvider" -> identity.provider
        )
      )

  def authenticateAccessToken(
    accessToken: String
  )(using ctx: ExecutionContext): Consequence[AuthenticationResult] =
    for
      session <- _active_access_session_by_token(accessToken)
      user <- _load_user_account(session.userAccountId)
      _ <- requireAuthenticatable(user)
    yield
      _authentication_result(user, session, accessToken)

  def authenticateRefreshToken(
    refreshToken: String
  )(using ctx: ExecutionContext): Consequence[AuthenticationResult] =
    for
      session <- _active_refresh_session_by_token(refreshToken)
      user <- _load_user_account(session.userAccountId)
      _ <- requireAuthenticatable(user)
    yield
      _authentication_result(user, session, refreshToken)

  private def _load_user_account(
    userid: EntityId
  )(using ctx: ExecutionContext): Consequence[UserAccountEntity] =
    EntityStore.standard().load[UserAccountEntity](userid).flatMap {
      case Some(user) => Consequence.success(user)
      case None => _load_user_account_from_raw(userid)
    }

  private def _load_user_account_from_raw(
    userid: EntityId
  )(using ctx: ExecutionContext): Consequence[UserAccountEntity] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(UserAccountQuery.collectionId)
      result <- ctx.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))
      record <- Consequence.successOrEntityNotFound(
        _normalize_data_store_records(result.records.toVector).find(_record_entity_id_matches(_, userid))
      )(userid)
      user <- UserAccountEntity.createC(record)
    yield
      user

  private def _active_refresh_session_by_token(
    token: String
  )(using ctx: ExecutionContext): Consequence[RefreshSessionEntity] =
    val hashed = _token_hash(token)
    _raw_refresh_sessions_by_token_hash(hashed).flatMap { sessions =>
      sessions.find(isActiveRefreshSession) match
        case Some(session) => Consequence.success(session)
        case None => Consequence.securityAuthenticationRequired("No active refresh session matches the current refresh token.")
    }

  private def _raw_refresh_sessions_by_token_hash(
    hashedtoken: String
  )(using ctx: ExecutionContext): Consequence[Vector[RefreshSessionEntity]] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(RefreshSessionQuery.collectionId)
      result <- ctx.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))
      sessions <- _normalize_data_store_records(result.records.toVector).traverse(RefreshSessionEntity.createC)
    yield
      sessions.filter(_.tokenHash.value == hashedtoken)

  private def _active_federated_identity(
    identity: VerifiedFederatedIdentity
  )(using ctx: ExecutionContext): Consequence[FederatedIdentityEntity] =
    _raw_federated_identities(identity).flatMap {
      case Vector() =>
        Consequence.securityAuthenticationRequired("No federated identity matches the verified provider subject.")
      case Vector(link) if link.revokedAt.isEmpty =>
        Consequence.success(link)
      case Vector(_) =>
        Consequence.securityAuthenticationRequired("The federated identity link is revoked.")
      case _ =>
        Consequence.stateConflict("Multiple federated identity links match the verified provider subject.")
    }

  private def _raw_federated_identities(
    identity: VerifiedFederatedIdentity
  )(using ctx: ExecutionContext): Consequence[Vector[FederatedIdentityEntity]] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(FederatedIdentityQuery.collectionId)
      result <- ctx.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))
      identities <- _normalize_data_store_records(result.records.toVector).traverse(FederatedIdentityEntity.createC)
    yield
      identities.filter(link =>
        link.provider.value == identity.provider &&
          link.externalSubject.value == identity.externalSubject
      )

  private def _load_federated_identity(
    identityid: EntityId
  )(using ctx: ExecutionContext): Consequence[FederatedIdentityEntity] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(FederatedIdentityQuery.collectionId)
      result <- ctx.dataStoreSpace.search(cid, DsQueryDirective(DsQuery.Empty))
      record <- Consequence.successOrEntityNotFound(
        _normalize_data_store_records(result.records.toVector).find(_record_entity_id_matches(_, identityid))
      )(identityid)
      identity <- FederatedIdentityEntity.createC(record)
    yield
      identity

  private def _touch_federated_identity(
    identityid: EntityId,
    authenticatedat: Instant
  )(using ctx: ExecutionContext): Consequence[Unit] =
    for
      cid <- ctx.entityStoreSpace.dataStoreCollection(FederatedIdentityQuery.collectionId)
      ds <- ctx.dataStoreSpace.dataStore(cid)
      _ <- ds.update(
        cid,
        org.goldenport.cncf.datastore.DataStore.EntryId(identityid),
        _data_store_update_record(Record.dataAuto("lastAuthenticatedAt" -> authenticatedat))
      )
    yield
      ()

  private def _record_entity_id_matches(record: Record, id: EntityId): Boolean =
    record.getAsC[EntityId]("id").toOption.flatten.exists(_ == id) ||
      record.getString("id").contains(id.print)

  private def _normalize_data_store_records(records: Vector[Record]): Vector[Record] =
    records.map(_normalize_data_store_record)

  private def _normalize_data_store_record(record: Record): Record =
    normalizeDataStoreRecord(record)

  private def _authentication_result(
    user: UserAccountEntity,
    session: AccessSessionEntity,
    accesstoken: String
  ): AuthenticationResult =
    AuthenticationResult(
      principalId = PrincipalId(_public_principal_id(user)),
      attributes = Map(
        "publicPrincipalId" -> _public_principal_id(user),
        "userAccountId" -> user.id.print,
        "role" -> "user",
        "privilege" -> "user",
        "email" -> user.email.value,
        "loginName" -> user.loginName.map(_.value).orNull,
        "handle" -> user.loginName.map(_.value).orNull,
        "locale" -> user.locale.map(_.toLanguageTag).orNull,
        "timeZone" -> user.timeZone.map(_.getID).orNull,
        "shortid" -> user.id.parts.entropy,
        "accessToken" -> accesstoken
      ).collect { case (k, v) if v != null && v.nonEmpty => k -> v },
      capabilities = Set(Capability("user")),
      level = SecurityLevel("user"),
      subjectKind = SubjectKind.User,
      session = Some(
        SessionContext(
          sessionId = Some(sessionIdValue(session.id)),
          tokenId = Some(sessionIdValue(session.id)),
          tokenKind = Some("access"),
          authenticatedAt = _parse_instant(session.issuedAt),
          expiresAt = _parse_instant(session.expiresAt),
          refreshSessionId = _public_refresh_session_id(session),
          attributes = _session_attributes(session.clientId.map(_.value), session.deviceInfo.map(_.value), session.ipAddress, session.userAgent.map(_.value)) ++ _session_display_attributes(user.locale, user.timeZone)
        )
      )
    )

  private def _authentication_result(
    user: UserAccountEntity,
    session: RefreshSessionEntity,
    refreshtoken: String
  ): AuthenticationResult =
    AuthenticationResult(
      principalId = PrincipalId(_public_principal_id(user)),
      attributes = Map(
        "publicPrincipalId" -> _public_principal_id(user),
        "userAccountId" -> user.id.print,
        "role" -> "user",
        "privilege" -> "user",
        "email" -> user.email.value,
        "loginName" -> user.loginName.map(_.value).orNull,
        "handle" -> user.loginName.map(_.value).orNull,
        "locale" -> user.locale.map(_.toLanguageTag).orNull,
        "timeZone" -> user.timeZone.map(_.getID).orNull,
        "shortid" -> user.id.parts.entropy,
        "refreshToken" -> refreshtoken
      ).collect { case (k, v) if v != null && v.nonEmpty => k -> v },
      capabilities = Set(Capability("user")),
      level = SecurityLevel("user"),
      subjectKind = SubjectKind.User,
      session = Some(
        SessionContext(
          sessionId = Some(sessionIdValue(session.id)),
          tokenId = Some(sessionIdValue(session.id)),
          tokenKind = Some("refresh"),
          authenticatedAt = _parse_instant(session.issuedAt),
          expiresAt = _parse_instant(session.expiresAt),
          refreshSessionId = Some(sessionIdValue(session.id)),
          attributes = _session_attributes(session.clientId.map(_.value), session.deviceInfo.map(_.value), session.ipAddress, session.userAgent.map(_.value)) ++ _session_display_attributes(user.locale, user.timeZone)
        )
      )
    )


  private def _authentication_result(
    user: UserAccountEntity,
    session: AccessSessionEntity
  ): AuthenticationResult =
    AuthenticationResult(
      principalId = PrincipalId(_public_principal_id(user)),
      attributes = Map(
        "publicPrincipalId" -> _public_principal_id(user),
        "userAccountId" -> user.id.print,
        "role" -> "user",
        "privilege" -> "user",
        "email" -> user.email.value,
        "loginName" -> user.loginName.map(_.value).orNull,
        "handle" -> user.loginName.map(_.value).orNull,
        "locale" -> user.locale.map(_.toLanguageTag).orNull,
        "timeZone" -> user.timeZone.map(_.getID).orNull,
        "shortid" -> user.id.parts.entropy
      ).collect { case (k, v) if v != null && v.nonEmpty => k -> v },
      capabilities = Set(Capability("user")),
      level = SecurityLevel("user"),
      subjectKind = SubjectKind.User,
      session = Some(
        SessionContext(
          sessionId = Some(sessionIdValue(session.id)),
          tokenId = Some(sessionIdValue(session.id)),
          tokenKind = Some("access"),
          authenticatedAt = _parse_instant(session.issuedAt),
          expiresAt = _parse_instant(session.expiresAt),
          refreshSessionId = _public_refresh_session_id(session),
          attributes = _session_attributes(session.clientId.map(_.value), session.deviceInfo.map(_.value), session.ipAddress, session.userAgent.map(_.value)) ++ _session_display_attributes(user.locale, user.timeZone)
        )
      )
    )

  private[textus] def sessionIdValue(
    id: EntityId
  ): String =
    SessionId.unsafe(id.parts.entropy).value

  private def _public_refresh_session_id(session: AccessSessionEntity): Option[String] =
    session.refreshSessionId.flatMap(reference =>
      EntityId.parse(reference.value).toOption.map(sessionIdValue)
    )

  private def _public_principal_id(
    user: UserAccountEntity
  ): String =
    PublicPrincipalId.option(user.id.parts.entropy)
      .map(_.value)
      .getOrElse("user")

  private def _session_attributes(
    clientid: Option[String],
    deviceinfo: Option[String],
    ipaddress: Option[IpAddress],
    useragent: Option[String]
  ): Map[String, String] =
    Vector(
      clientid.map("clientId" -> _),
      deviceinfo.map("deviceInfo" -> _),
      ipaddress.map(x => "ipAddress" -> x.value),
      useragent.map("userAgent" -> _)
    ).flatten.toMap

  private def _session_display_attributes(
    locale: Option[Locale],
    timezone: Option[TimeZone]
  ): Map[String, String] =
    Vector(
      locale.map(x => "locale" -> x.toLanguageTag),
      timezone.map(x => "timeZone" -> x.getID)
    ).flatten.toMap

  private def _parse_instant(p: Instant): Option[Instant] =
    Some(p)

  private def _verification_code()(using ctx: ExecutionContext): String =
    val entropy = _secure_opaque_id("user-account.two-factor-verification-code")
    val code = java.lang.Long.parseUnsignedLong(entropy.take(16), 16) % 1000000L
    f"$code%06d"

  private object LoginWorkingSet:
    private val _users = TrieMap.empty[EntityId, UserAccountEntity]

    def upsert(user: UserAccountEntity): Unit =
      _users.put(user.id, user)

    def remove(id: EntityId): Unit =
      _users.remove(id)

    def contains(id: EntityId): Boolean =
      _users.contains(id)

    def _current_user_id(): Consequence[EntityId] =
      _users.keys.toVector match
        case Vector(id) => Consequence.success(id)
        case Vector() => Consequence.stateConflict("No active user account is available in working set.")
        case _ => Consequence.stateConflict("Multiple active user accounts are available in working set.")

    def snapshot: Vector[UserAccountEntity] =
      _users.values.toVector

    def clear(): Unit =
      _users.clear()

  private[textus] def resetLoginWorkingSetForTest(): Unit =
    LoginWorkingSet.clear()

  private[textus] def addLoggedInUserForTest(userId: EntityId)(using ExecutionContext): Consequence[Unit] =
    EntityStore.standard().load[UserAccountEntity](userId).flatMap {
      case Some(user) =>
        LoginWorkingSet.upsert(user)
        Consequence.unit
      case None =>
        Consequence.entityNotFound(s"User account not found for working set: ${userId.print}")
    }

  def create(componentCreate: ComponentCreate): Vector[Component] =
    Vector(_with_artifact_metadata(new ComponentFactory().createPrimary(componentCreate)))

  def createStandalone(): Component =
    _with_artifact_metadata(UserAccountComponent())

  private def _with_artifact_metadata(component: Component): Component =
    component.withArtifactMetadata(
      Component.ArtifactMetadata(
        sourceType = "standalone",
        name = "textus-user-account",
        version = CncfVersion.current,
        component = Some("textus-user-account")
      )
    )
