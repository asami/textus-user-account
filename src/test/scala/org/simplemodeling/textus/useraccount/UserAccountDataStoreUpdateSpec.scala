package org.simplemodeling.textus.useraccount

import cats.~>
import cats.syntax.all.*
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ConfigurationValue, ResolvedConfiguration}
import org.goldenport.cncf.action.{Action, ActionCall, FunctionalActionCall, ProcedureActionCall}
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.component.builtin.messagedeliverystub.MessageDeliveryStubComponent
import org.goldenport.cncf.context.{DataStoreContext, EntitySpaceContext, EntityStoreContext, ExecutionContext, Principal, PrincipalId, RuntimeContext, SecurityContext, SessionContext}
import org.goldenport.cncf.security.{AuthenticationRequest, SessionId}
import org.goldenport.cncf.datastore.{DataStore, DataStoreSpace, SearchableDataStore}
import org.goldenport.cncf.datastore.sql.SqlDataStore
import org.goldenport.datatype.{EmailAddress, Identifier, Name, ObjectId, PhoneNumber}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.protocol.operation.OperationResponse.RecordResponse
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.model.datatype.EntityId
import org.simplemodeling.model.value.{AuditAttributes, ContentAttributes, ContextualAttributes, DescriptiveAttributes, IdentityPresentation, LifecycleAttributes, MediaAttributes, NameAttributes, OrganizationSupport, PersonalProfile, PublicationAttributes, ResourceAttributes, SecurityAttributes}
import org.simplemodeling.textus.useraccount.entity.create.{AccessSession => AccessSessionCreateEntity}
import org.simplemodeling.textus.useraccount.entity.create.{Credential => CredentialCreateEntity}
import org.simplemodeling.textus.useraccount.entity.create.{UserProfile => UserProfileCreateEntity}
import org.simplemodeling.textus.useraccount.entity.create.{UserAccount => UserAccountCreateEntity}
import org.simplemodeling.textus.useraccount.entity.query.{AccessSession => AccessSessionQuery, FederatedIdentity => FederatedIdentityQuery, RefreshSession => RefreshSessionQuery, UserAccount => UserAccountQuery, UserProfile => UserProfileQuery}
import org.simplemodeling.textus.useraccount.entity.update.{AccessSession => AccessSessionUpdateEntity, FederatedIdentity => FederatedIdentityUpdateEntity, UserAccount => UserAccountUpdateEntity}
import org.simplemodeling.textus.useraccount.entity.create.UserAccount.given
import org.simplemodeling.textus.useraccount.datatype.{UserAccountLoginName, UserAccountPasswordHash, UserAccountSessionReference, UserAccountTokenHash}
import org.goldenport.cncf.entity.{EntityPersistent, EntityPersistentUpdate, EntityQuery, EntityStore}
import java.net.URI
import java.security.MessageDigest

/*
 * @since   Apr.  7, 2026
 *  version Apr. 25, 2026
 *  version Jun. 18, 2026
 *  version Jul. 22, 2026
 *  version Aug.  5, 2026
 * @version Nov.  6, 2026
 * @author  ASAMI, Tomoharu
 */
final class UserAccountDataStoreUpdateSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _lifecycle_attributes: LifecycleAttributes =
    LifecycleAttributes(
      java.time.Instant.EPOCH,
      java.time.Instant.EPOCH,
      Identifier("system"),
      Identifier("system"),
      org.simplemodeling.model.statemachine.PostStatus.default,
      org.simplemodeling.model.statemachine.Aliveness.default
    )

  "Native operation component store binding" should {
    "authorize against the persisted account before action execution while restoring the empty borrowed fallback" in {
      _with_separate_application_store { (fixture, component, persisted) =>
        given ExecutionContext = fixture.executioncontext
        val space = summon[ExecutionContext].dataStoreSpace
        val original = space.captureBinding()
        val userid = _user_account_id("operation_store_owner")
        val missingid = _user_account_id("operation_store_missing")
        val principalid = userid.parts.entropy
        Given("an account present only in the component SQL store, with a separate empty borrowed fallback")
        val seedctx = _fixture(persisted).executioncontext
        _seed_user_account(userid, principalid, "operation-store@example.com")(using seedctx).TAKE
        val collection = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(UserAccountQuery.collectionId).TAKE
        val entry = summon[ExecutionContext].entityStoreSpace.dataStoreEntryId(userid).TAKE
        space.dataStore(collection).TAKE.load(collection, entry).TAKE shouldBe None
        _stored_record(userid) shouldBe None
        val factory = new ComponentFactory()
        val policy = org.goldenport.cncf.operation.CmlOperationAccess("owner_or_manager", Some("UserAccount"), Some("userAccountId"))
        val scenarios = Vector(
          (_with_security(fixture, principalid, withaccesstoken = false), userid, Some(200)),
          (_with_security(fixture, "another_owner", withaccesstoken = false), userid, Some(403)),
          (_with_security(fixture, "another_owner", withaccesstoken = false), missingid, Some(404)),
          (_with_security(fixture, SecurityContext.Privilege.ApplicationContentManager.principalId.value,
            withaccesstoken = false, privilege = SecurityContext.Privilege.ApplicationContentManager), userid, Some(200)))
        scenarios.foreach { (ctx, target, expected) =>
          val request = Request.ofService("User", "getMyAccount", properties = List(Property("userAccountId", target.print, None)))
          val action = component.logic.makeOperationRequest(request).TAKE.asInstanceOf[Action]
          val core = ActionCall.Core(action, ctx, Some(component), None)
          When("both native factory authorization entry points inspect the selected account")
          val access = factory.authorizeOperationAccess(action, policy, core).get
          val entity = factory.authorizeOperationEntity(action, "UserAccount", core).get
          Then("self and manager remain allowed, foreign existing remains denied and true absence remains not found")
          Vector(access, entity).foreach { result =>
            result.fold(conclusion => Some(conclusion.status.webCode.code), _ => Some(200)) shouldBe expected
          }
          space.captureBinding() shouldBe original
          space.dataStore(collection).TAKE.load(collection, entry).TAKE shouldBe None
          if (expected.contains(403) || expected.contains(404)) {
            When("the same query passes through the real public operation and ActionEngine")
            val result = _execute_request(component, ctx, request)
            Then("the pre-action authorization retains the same structured status")
            result.fold(conclusion => Some(conclusion.status.webCode.code), _ => Some(200)) shouldBe expected
            space.captureBinding() shouldBe original
          }
        }
        When("the actual self query executes after factory authorization")
        val selfctx = _with_security(fixture, principalid, withaccesstoken = false,
          extraattributes = Map("userAccountId" -> userid.print))
        val self = _execute_request(component, selfctx, Request.ofService("User", "getMyAccount"))
        Then("the native Entity read succeeds from the configured component store and restores its caller")
        self.toOption should not be empty
        space.captureBinding() shouldBe original
        persisted.load(collection, entry).TAKE should not be empty
      }
    }

    "resolve canonical and historical current-session references in the application store and revoke only that pair" in {
      Vector(false, true).foreach { historical =>
        _with_separate_application_store { (fixture, component, persisted) =>
          given ExecutionContext = fixture.executioncontext
          val space = summon[ExecutionContext].dataStoreSpace
          val original = space.captureBinding()
          val userid = _user_account_id("operation_store_logout")
          val principalid = userid.parts.entropy
          Given("two persisted session pairs that are absent from the caller's empty borrowed fallback")
          val seedctx = _fixture(persisted).executioncontext
          _seed_user_account(userid, principalid, "operation-logout@example.com")(using seedctx).TAKE
          val pairs = Vector("current", "other").map { label =>
            val refresh = _seed_refresh_session(userid, principalid, "fixture-refresh-" + label)(using seedctx).TAKE
            val access = _seed_access_session(userid, principalid, "fixture-access-" + label, Some(refresh))(using seedctx).TAKE
            (access, refresh)
          }
          val current = pairs.head._1
          val reference = if (historical) current.print else ComponentFactory.sessionIdValue(current)
          val session = SessionContext(sessionId = Some(reference), tokenKind = Some("access"))
          val ctx = fixture.contextfor(_security_context(principalid, withaccesstoken = false,
            extraattributes = Map("userAccountId" -> userid.print), session = Some(session)))
          When("public logout receives the original session reference without any access token")
          val result = _execute_request(component, ctx, Request.ofService("User", "logout",
            properties = List(Property("userAccountId", userid.print, None))))
          Then("logout succeeds and restores the borrowed caller binding")
          result.toOption should not be empty
          space.captureBinding() shouldBe original
          space.bindDataStore(persisted)
          try {
            val accesses = _stored_records(AccessSessionQuery.collectionId)
            val refreshes = _stored_records(RefreshSessionQuery.collectionId)
            And("only the current access and linked refresh are revoked; the other pair remains active")
            accesses.find(_.getString("id").contains(current.print)).flatMap(_.getString("revokedAt")) should not be empty
            refreshes.find(_.getString("id").contains(pairs.head._2.print)).flatMap(_.getString("revokedAt")) should not be empty
            accesses.find(_.getString("id").contains(pairs.last._1.print)).get.getString("revokedAt") shouldBe None
            refreshes.find(_.getString("id").contains(pairs.last._2.print)).get.getString("revokedAt") shouldBe None
          } finally space.restoreBinding(original)
          val collection = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId).TAKE
          val entry = summon[ExecutionContext].entityStoreSpace.dataStoreEntryId(current).TAKE
          space.dataStore(collection).TAKE.load(collection, entry).TAKE shouldBe None
        }
      }
    }
  }

  "test-owned datastore" should {
    "direct datastore mutation" which {
      "persist direct updates for a seeded user account" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        given ExecutionContext = fixture.executioncontext
        val userid = _user_account_id("probe")
        _seed_user_account(userid, "probe_principal", "probe@example.com").toOption.isDefined shouldBe true

        val cid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(userid).toOption.get
        val eid = summon[ExecutionContext].entityStoreSpace.dataStoreEntryId(userid).toOption.get
        val datastore = summon[ExecutionContext].dataStoreSpace.dataStore(cid).toOption.get

        When("the direct datastore update is applied")
        val updateresult = datastore.update(
          cid,
          eid,
          Record.dataAuto(
            "emailVerifiedAt" -> "2026-04-07T00:00:00Z",
            "phoneNumber" -> "+819012345678"
          )
        ).toOption.isDefined

        Then("the direct datastore update succeeds")
        updateresult shouldBe true

        When("the updated record is loaded")
        val stored = datastore.load(cid, eid).toOption.flatten.map(ComponentFactory.normalizeDataStoreRecord)
        withClue(s"stored=${stored.map(_.fields.map(f => f.key -> f.value).toVector)}") {
          Then("the expected behavior is observed")
          stored.flatMap(_.getString("emailVerifiedAt")) shouldBe Some("2026-04-07T00:00:00Z")
          stored.flatMap(_.getString("phoneNumber")) shouldBe Some("+819012345678")
        }
      }

    }
    "federated authentication and profile configuration" which {
      "resolve only linked verified federated identities through ordinary sessions" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        given ExecutionContext = fixture.executioncontext
        val userid = _user_account_id("federated_identity")
        val identity = VerifiedFederatedIdentity.create(
          provider = "google",
          externalSubject = " provider-subject-001 ",
          authenticatedAt = java.time.Instant.parse("2026-07-22T00:00:00Z")
        ).toOption.get
        _seed_user_account(userid, "federated_owner", "federated@example.com").toOption.isDefined shouldBe true

        When("an unlinked verified subject is resolved")
        val unlinked = ComponentFactory.authenticateFederatedIdentity(identity)

        Then("authentication fails without creating a session")
        unlinked.toOption shouldBe empty
        _stored_records(AccessSessionQuery.collectionId) shouldBe empty
        _stored_records(RefreshSessionQuery.collectionId) shouldBe empty

        When("the subject is explicitly linked")
        val linked = ComponentFactory.linkFederatedIdentity(userid, identity)
        val duplicate = ComponentFactory.linkFederatedIdentity(userid, identity)

        Then("the provider and subject key remains unique")
        linked.toOption.isDefined shouldBe true
        duplicate.toOption shouldBe empty
        duplicate.toString.toLowerCase(java.util.Locale.ROOT) should include("already linked")
        _stored_records(FederatedIdentityQuery.collectionId).flatMap(_.getString("externalSubject")) shouldBe Vector(" provider-subject-001 ")
        _stored_records(FederatedIdentityQuery.collectionId).flatMap(_.getString("linkedAt")) should not contain identity.authenticatedAt.toString

        When("the linked verified subject is authenticated")
        val result = ComponentFactory.authenticateFederatedIdentity(identity)
        val authenticated = result.toOption.get

        Then("the ordinary access and refresh sessions are issued without secrets")
        authenticated.attributes.get("authenticationMethod") shouldBe Some("federated")
        authenticated.attributes.get("federationProvider") shouldBe Some("google")
        authenticated.attributes.keySet should not contain "accessToken"
        authenticated.attributes.keySet should not contain "refreshToken"
        authenticated.session.flatMap(_.refreshSessionId) should not be empty
        _stored_records(AccessSessionQuery.collectionId).count(_.getString("userAccountId").contains(userid.print)) shouldBe 1
        _stored_records(RefreshSessionQuery.collectionId).count(_.getString("userAccountId").contains(userid.print)) shouldBe 1
        _stored_records(FederatedIdentityQuery.collectionId).flatMap(_.getAny("lastAuthenticatedAt")).nonEmpty shouldBe true

        When("the link is revoked")
        val linkedidentity = linked.toOption.get
        val identitycollection = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(FederatedIdentityQuery.collectionId).toOption.get
        val identitystore = summon[ExecutionContext].dataStoreSpace.dataStore(identitycollection).toOption.get
        val revocation = identitystore.update(
          identitycollection,
          org.goldenport.cncf.datastore.DataStore.EntryId(linkedidentity.id),
          _native_changes(linkedidentity.id, FederatedIdentityUpdateEntity.createC(
            Record.dataAuto("revokedAt" -> java.time.Instant.parse("2026-07-22T01:00:00Z"))
          ).TAKE)
        )
        Then("the link revocation is persisted")
        revocation.toOption.isDefined shouldBe true
        When("the revoked link is authenticated")
        val revoked = ComponentFactory.authenticateFederatedIdentity(identity)

        Then("authentication is rejected and no additional session is issued")
        revoked.toOption shouldBe empty
        revoked.toString.toLowerCase(java.util.Locale.ROOT) should include("revoked")
        _stored_records(AccessSessionQuery.collectionId).count(_.getString("userAccountId").contains(userid.print)) shouldBe 1
        _stored_records(RefreshSessionQuery.collectionId).count(_.getString("userAccountId").contains(userid.print)) shouldBe 1
      }

      "enforce the resolved auth profile before local or federated authentication" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        given ExecutionContext = fixture.executioncontext

        When("local password authentication is disabled")
        val localdisabled = _component(_auth_profile_configuration(
          localpasswordenabled = false,
          federationenabled = false,
          providers = ""
        )).authenticationProviders.head.login(
          AuthenticationRequest(Map("email" -> "profile@example.com", "password" -> "secret"))
        )

        Then("a password request is rejected before credential lookup")
        localdisabled.toOption shouldBe empty
        localdisabled.toString.toLowerCase(java.util.Locale.ROOT) should include("local password authentication is disabled")

        When("a federation provider is outside the enabled profile")
        val providerdisabled = _component(_auth_profile_configuration(
          localpasswordenabled = true,
          federationenabled = true,
          providers = "github"
        )).authenticationProviders.head.authenticate(
          AuthenticationRequest(Map(
            "federation.provider" -> "google",
            "federation.assertion" -> "provider-proof"
          ))
        )

        Then("the callback is rejected without adapter invocation")
        providerdisabled.toOption shouldBe empty
        providerdisabled.toString.toLowerCase(java.util.Locale.ROOT) should include("not enabled")

        When("a profile-enabled provider has no registered adapter")
        val adaptermissing = _component(_auth_profile_configuration(
          localpasswordenabled = true,
          federationenabled = true,
          providers = "google"
        )).authenticationProviders.head.authenticate(
          AuthenticationRequest(Map(
            "federation.provider" -> "google",
            "federation.assertion" -> "provider-proof"
          ))
        )

        Then("the callback fails closed rather than falling back to another method")
        adaptermissing.toOption shouldBe empty
        adaptermissing.toString.toLowerCase(java.util.Locale.ROOT) should include("no registered adapter")

        When("a profile-enabled provider with a registered verified-identity adapter is prepared")
        val userid = _user_account_id("profile_adapter")
        val identity = VerifiedFederatedIdentity.create("google", "profile-adapter-subject").toOption.get
        val seedresult = _seed_user_account(userid, "profile_adapter_owner", "profile-adapter@example.com")
        val linkresult = ComponentFactory.linkFederatedIdentity(userid, identity)

        var adapterinvoked = false
        val component = _component(
          new ComponentFactory {
            override def federatedAuthenticationAdapters: Vector[FederatedAuthenticationAdapter] = Vector(
              new FederatedAuthenticationAdapter {
                val provider: String = "google"
                def authenticate(request: AuthenticationRequest)(using ExecutionContext) = {
                  adapterinvoked = true
                  org.goldenport.Consequence.success(identity)
                }
              }
            )
          },
          _auth_profile_configuration(
            localpasswordenabled = false,
            federationenabled = true,
            providers = "google"
          )
        )

        Then("the provider account and verified identity preparation succeeds")
        seedresult.toOption.isDefined shouldBe true
        linkresult.toOption.isDefined shouldBe true

        When("the registered verified-identity adapter authenticates the provider assertion")
        val adapterselected = component.authenticationProviders.head.authenticate(
          AuthenticationRequest(Map(
            "federation.provider" -> "google",
            "federation.assertion" -> "provider-proof"
          ))
        )

        Then("only that adapter produces the standard internal authentication result")
        adapterinvoked shouldBe true
        adapterselected.toOption.flatten.map(_.attributes.get("federationProvider")) shouldBe Some(Some("google"))
        _stored_records(AccessSessionQuery.collectionId).count(_.getString("userAccountId").contains(userid.print)) shouldBe 1
      }

    }
    "component datastore mutation" which {
      "persist direct datastore updates executed through ActionEngine" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        given ExecutionContext = fixture.executioncontext
        val component = _component()
        val userid = _user_account_id("probe_action")
        _seed_user_account(userid, "probe_principal", "probe-action@example.com").toOption.isDefined shouldBe true

        val action = ProbeUpdateAction(userid)
        val call = component.logic.createActionCall(action, fixture.executioncontext)
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the direct update action succeeds")
        result.toOption.isDefined shouldBe true

        When("the updated record is loaded")
        val cid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(userid).toOption.get
        val eid = summon[ExecutionContext].entityStoreSpace.dataStoreEntryId(userid).toOption.get
        val datastore = summon[ExecutionContext].dataStoreSpace.dataStore(cid).toOption.get
        val stored = datastore.load(cid, eid).toOption.flatten.map(ComponentFactory.normalizeDataStoreRecord)
        withClue(s"stored=${stored.map(_.fields.map(f => f.key -> f.value).toVector)}") {
          Then("the updated record contains the direct change")
          stored.flatMap(_.getString("emailVerifiedAt")) shouldBe Some("2026-04-07T00:00:00Z")
        }
      }

      "persist typed patch updates through entity_update action execution" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val userid = _user_account_id("typed_update")
        _seed_user_account(userid, "probe_principal", "typed-update@example.com").toOption.isDefined shouldBe true

        val action = ProbeEntityPatchAction(userid)
        val managerctx = _with_security(
          fixture,
          "probe_principal",
          privilege = SecurityContext.Privilege.ApplicationContentManager
        )
        val call = action.createCall(ActionCall.Core(action, managerctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the typed patch action succeeds")
        result.toOption.isDefined shouldBe true

        When("the patched record is loaded")
        val cid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(userid).toOption.get
        val dsid = summon[ExecutionContext].entityStoreSpace.dataStoreEntryId(userid).toOption.get
        val datastore = summon[ExecutionContext].dataStoreSpace.dataStore(cid).toOption.get
        val stored = _stored_record(userid)
        withClue(s"stored=${stored.map(_.fields.map(f => f.key -> f.value).toVector)}") {
          Then("the patched record contains the typed change")
          stored.flatMap(_.getAny("emailVerifiedAt")) should not be empty
        }
      }

      "normalize datastore key aliases with last non-null value precedence" in {
        Given("the scenario preconditions are established")
        When("the behavior under test is executed")
        val compatible = ComponentFactory.normalizeDataStoreRecord(
          Record.dataAuto(
            "email_verified_at" -> "2026-04-07T00:00:00Z",
            "emailVerifiedAt" -> "2026-04-07T00:00:00Z"
          )
        )
        val latest = ComponentFactory.normalizeDataStoreRecord(
          Record.dataAuto(
            "emailVerifiedAt" -> "2026-04-07T00:00:00Z",
            "email_verified_at" -> "2026-04-08T00:00:00Z"
          )
        )
        Then("the normalized aliases preserve the latest non-null value")
        compatible.getString("emailVerifiedAt") shouldBe Some("2026-04-07T00:00:00Z")
        latest.getString("emailVerifiedAt") shouldBe Some("2026-04-08T00:00:00Z")
      }

    }
    "authorization and account lifecycle" which {
      "execute login with a manually built UserLogin" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_manual")
        _seed_user_account(userid, ownerprincipalid, "integration-manual@example.com").toOption.isDefined shouldBe true
        _seed_credential(userid, ownerprincipalid, "secret").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        val request = Request.ofService(
          "User",
          "login",
          properties = List(
            Property("email", "integration-manual@example.com", None),
            Property("password", "secret", None)
          )
        )
        val action = org.simplemodeling.textus.useraccount.UserAccountComponent.UserService.UserLogin.unsafeForTest(
          request,
          request.toRecord
        )
        val call = component.logic.createActionCall(action, anonymousctx)
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the login action succeeds")
        result.toOption.isDefined shouldBe true
        When("the issued login result is inspected")
        val sessions = {
          val cid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId).toOption.get
          _stored_records(AccessSessionQuery.collectionId)
        }
        val response = result.toOption.get.asInstanceOf[RecordResponse].record
        val accesssessionid = response.getString("accessSessionId").getOrElse(fail("missing accessSessionId"))
        val refreshsessionid = response.getString("refreshSessionId").getOrElse(fail("missing refreshSessionId"))
        Then("the login result exposes the issued session pair")
        sessions.count(_.getString("userAccountId").contains(userid.print)) shouldBe 1
        response.getString("accessToken") should not be empty
        response.getString("accessSessionId") should not be empty
        response.getString("refreshToken") should not be empty
        response.getString("refreshSessionId") should not be empty
        accesssessionid.length should be <= 64
        refreshsessionid.length should be <= 64
        SessionId.create(accesssessionid).toOption should not be empty
        SessionId.create(refreshsessionid).toOption should not be empty
      }

      "reject anonymous-only login under an authenticated caller context" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_authenticated_caller")
        _seed_user_account(userid, ownerprincipalid, "integration-authenticated@example.com", loginname = Some("authenticated-login")).toOption.isDefined shouldBe true
        _seed_credential(userid, ownerprincipalid, "secret").toOption.isDefined shouldBe true

        val staleaccesssessionid = _access_session_id("stale_authenticated_caller").print
        val authenticatedctx = _with_security(
          fixture,
          userid.print,
          extraattributes = Map("accessToken" -> staleaccesssessionid)
        )
        When("the behavior under test is executed")
        val result = _execute_request(
          component,
          authenticatedctx,
          Request.ofService(
            "User",
            "login",
            properties = List(
              Property("username", "authenticated-login", None),
              Property("password", "secret", None)
            )
          )
        )

        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe false
      }

      "execute login after side-effect update wiring" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_only")
        _seed_user_account(
          userid,
          ownerprincipalid,
          "integration@example.com",
          phonenumber = Some("+819012345678")
        ).toOption.isDefined shouldBe true
        _seed_credential(userid, ownerprincipalid, "secret").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        When("the behavior under test is executed")
        val result = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "login",
            properties = List(
              Property("email", "integration@example.com", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "register exact case-sensitive login names and enforce exact uniqueness" in {
        Given("an anonymous registration context")
        val fixture = _fixture()
        val component = _component()
        val anonymousctx = _with_security(
          fixture,
          "register_lookup_owner",
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )

        When("a lowercase login name is registered and resolved by exact lookup")
        val registered = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "register",
            properties = List(
              Property("name", "Alice", None),
              Property("title", "member", None),
              Property("loginName", "alice", None),
              Property("email", "alice@example.com", None),
              Property("password", "secret", None),
              Property("locale", "ja-JP", None),
              Property("timeZone", "Asia/Tokyo", None)
            )
          )
        )
        Then("the lowercase login name is registered successfully")
        withClue(s"registered=$registered") {
          registered.toOption.isDefined shouldBe true
        }

        When("the exact lowercase login name is looked up")
        val lookedup = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "lookupUserByLoginName",
            properties = List(Property("loginName", "alice", None))
          )
        )
        Then("the exact lowercase lookup succeeds")
        lookedup.toOption.isDefined shouldBe true
        When("the exact lookup response is inspected")
        val response = lookedup.toOption.get.asInstanceOf[RecordResponse].record
        Then("the stored value is preserved by exact lookup")
        response.getString("loginName").orElse(response.getString("loginName")) shouldBe Some("alice")
        response.getString("email") shouldBe Some("alice@example.com")
        response.getString("locale") shouldBe Some("ja-JP")
        response.getString("timeZone").orElse(response.getString("timeZone")) shouldBe Some("Asia/Tokyo")

        When("a differently cased login name is looked up")
        val wrongcase = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "lookupUserByLoginName",
            properties = List(Property("loginName", "Alice", None))
          )
        )
        Then("the differently cased lookup is rejected")
        wrongcase.isFaillure shouldBe true

        When("the differently cased identity is registered")
        val casevariant = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "register",
            properties = List(
              Property("name", "Alice Uppercase", None),
              Property("title", "member", None),
              Property("loginName", "Alice", None),
              Property("email", "alice-uppercase@example.com", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("the differently cased identity can be registered independently")
        casevariant.toOption.isDefined shouldBe true

        When("the exact lowercase identity is registered again with another email")
        val duplicate = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "register",
            properties = List(
              Property("name", "Alice Duplicate", None),
              Property("title", "member", None),
              Property("loginName", "alice", None),
              Property("email", "alice-duplicate@example.com", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("the exact duplicate is rejected even when its email differs")
        duplicate.isFaillure shouldBe true
      }

      "give self-registered accounts their canonical native owner while retaining management ownership" in {
        Given("an anonymous caller and the ordinary native account component")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val anonymousctx = _with_security(fixture, "registration_caller", withaccesstoken = false, extraattributes = Map("anonymous" -> "true"))
        val collection = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(UserAccountQuery.collectionId).TAKE
        val datastore = summon[ExecutionContext].dataStoreSpace.dataStore(collection).TAKE

        Vector("provisionalRegistration", "register").foreach { operation =>
          When("the public registration operation receives its required input and creates an account")
          val registered = _execute_request(component, anonymousctx, Request.ofService(
            "User", operation,
            properties = List(
              Property("name", "Self Account", None),
              Property("title", "member", None),
              Property("loginName", operation, None),
              Property("email", s"$operation@example.com", None),
              Property("password", "secret", None)
            ) ++ (if (operation == "provisionalRegistration")
              List(Property("identifier", s"$operation@example.com", None))
            else
              Nil)
          ))
          Then("the stored owner is the new account principal rather than the anonymous creator")
          val registrationstatus = registered.fold(conclusion => conclusion.status.webCode.code.toString, _ => "success")
          withClue(s"$operation registration status=$registrationstatus: ") {
            registered.toOption.isDefined shouldBe true
          }
          val record = registered.toOption.get.asInstanceOf[RecordResponse].record
          val id = record.getAsC[EntityId]("id").TAKE.get
          val entry = summon[ExecutionContext].entityStoreSpace.dataStoreEntryId(id).TAKE
          val stored = datastore.load(collection, entry).TAKE.get
          val attributes = SecurityAttributes.fromRecord(stored).get
          SecurityAttributes.roleFor(attributes, id.parts.entropy, _ => false) shouldBe Some("owner")
          SecurityAttributes.roleFor(attributes, "registration_caller", _ => false) shouldBe Some("other")
          attributes.rights.group shouldBe SecurityAttributes.Rights.Permissions.none
          attributes.rights.other shouldBe SecurityAttributes.Rights.Permissions.none

          if (operation == "register") {
            When("the real authentication provider logs in the newly registered account")
            val authenticated = component.authenticationProviders.head.login(AuthenticationRequest(Map(
              "username" -> operation, "password" -> "secret"
            )))(using anonymousctx).TAKE.get
            val ownerctx = fixture.contextfor(authenticated.toSecurityContext)
            val self = _execute_request(component, ownerctx, Request.ofService("User", "getMyAccount"))
            Then("the server-derived principal can read its account through native Entity authorization")
            authenticated.principalId.value shouldBe id.parts.entropy
            SecurityAttributes.roleFor(attributes, authenticated.principalId.value, _ => false) shouldBe Some("owner")
            self.toOption.isDefined shouldBe true

            When("a different ordinary principal targets the same account")
            val foreignctx = _with_security(fixture, "foreign_account", extraattributes = Map("userAccountId" -> id.print))
            val foreign = _execute_request(component, foreignctx, Request.ofService("User", "getMyAccount"))
            Then("the native read guard denies that principal")
            foreign.toOption shouldBe empty
            val status = foreign match {
              case org.goldenport.Consequence.Failure(conclusion) => Some(conclusion.status.webCode.code)
              case _ => None
            }
            status shouldBe Some(403)
          }
        }

        When("a manager creates an account through the management operation")
        val managerid = SecurityContext.Privilege.ApplicationContentManager.principalId.value
        val managerctx = _with_security(fixture, managerid, privilege = SecurityContext.Privilege.ApplicationContentManager)
        val managed = _execute_request(component, managerctx, Request.ofService(
          "Management", "createUserAccount",
          properties = List(
            Property("name", "Managed Account", None),
            Property("title", "member", None),
            Property("loginName", "managed_account", None),
            Property("email", "managed-account@example.com", None),
            Property("status", "registered", None),
            Property("password", "secret", None)
          )
        ))
        Then("the existing management creator ownership is retained")
        val managementstatus = managed.fold(conclusion => conclusion.status.webCode.code.toString, _ => "success")
        withClue(s"management registration status=$managementstatus: ") {
          managed.toOption.isDefined shouldBe true
        }
        val managedid = managed.toOption.get.asInstanceOf[RecordResponse].record.getAsC[EntityId]("id").TAKE.get
        val managedentry = summon[ExecutionContext].entityStoreSpace.dataStoreEntryId(managedid).TAKE
        val managedrecord = datastore.load(collection, managedentry).TAKE.get
        val managedattributes = SecurityAttributes.fromRecord(managedrecord).get
        SecurityAttributes.roleFor(managedattributes, managerid, _ => false) shouldBe Some("owner")
      }

      "execute login for a registered user" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        val anonymousctx = _with_security(
          fixture,
          "register_login_owner",
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )

        When("a registered user is created")
        val registered = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "register",
            properties = List(
              Property("name", "Bob", None),
              Property("title", "member", None),
              Property("loginName", "bob", None),
              Property("email", "bob@example.com", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("registration succeeds")
        withClue(s"registered=$registered") {
          registered.toOption.isDefined shouldBe true
        }

        When("the registered user logs in")
        val login = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "login",
            properties = List(
              Property("identifier", "bob", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("login issues a session response")
        login.toOption.isDefined shouldBe true
        When("the issued login response is inspected")
        val response = login.toOption.get.asInstanceOf[RecordResponse].record
        Then("the issued session response contains the session pair")
        response.getString("accessToken") should not be empty
        response.getString("accessSessionId") should not be empty
        response.getString("refreshToken") should not be empty
        response.getString("userAccountId") should not be empty
        val (expecteduserid, expectedcredentialid) = _registered_authentication_ids(
          registered.toOption.get.asInstanceOf[RecordResponse].record
        )(using fixture.executioncontext)
        _check_authenticated_wire(response, expecteduserid, Some(expectedcredentialid))
      }

      "execute login for a registered user in SQLite datastore mode" in {
        Given("the scenario preconditions are established")
        val fixture = _sqlite_fixture()
        val component = _component()
        val anonymousctx = _with_security(
          fixture,
          "register_login_sqlite_owner",
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )

        When("a SQLite-backed registered user is created")
        val registered = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "register",
            properties = List(
              Property("name", "Sqlite Bob", None),
              Property("title", "member", None),
              Property("loginName", "sqlite-bob", None),
              Property("email", "sqlite-bob@example.com", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("registration succeeds")
        withClue(s"registered=$registered") {
          registered.toOption.isDefined shouldBe true
        }

        When("the SQLite-backed user logs in")
        val login = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "login",
            properties = List(
              Property("identifier", "sqlite-bob", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("login issues a session response")
        login.toOption.isDefined shouldBe true
        When("the issued SQLite login response is inspected")
        val response = login.toOption.get.asInstanceOf[RecordResponse].record
        Then("the issued SQLite session response contains the session pair")
        response.getString("accessToken") should not be empty
        response.getString("accessSessionId") should not be empty
        response.getString("refreshToken") should not be empty
        response.getString("userAccountId") should not be empty
        val (expecteduserid, expectedcredentialid) = _registered_authentication_ids(
          registered.toOption.get.asInstanceOf[RecordResponse].record
        )(using fixture.executioncontext)
        _check_authenticated_wire(response, expecteduserid, Some(expectedcredentialid))
      }

      "reject loginName lookup for suspended accounts" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val userid = _user_account_id("lookup_suspended")
        _seed_user_account(
          userid,
          "lookup_suspended_owner",
          "lookup-suspended@example.com",
          loginname = Some("suspended-user"),
          status = UserAccountStatus.suspended
        ).toOption.isDefined shouldBe true

        When("the behavior under test is executed")
        val lookedup = _execute_request(
          component,
          fixture.executioncontext,
          Request.ofService(
            "User",
            "lookupUserByLoginName",
            properties = List(Property("loginName", "suspended-user", None))
          )
        )
        Then("the expected behavior is observed")
        lookedup.isSuccess shouldBe false
      }

      "resolve current user id from persisted access session token" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "session_owner"
        val userid = _user_account_id("session_current")
        val token = "token-session_owner"
        _seed_user_account(userid, ownerprincipalid, "session-current@example.com").toOption.isDefined shouldBe true
        _seed_access_session(userid, ownerprincipalid, token).toOption.isDefined shouldBe true

        val authenticatedctx = _with_security(
          fixture,
          ownerprincipalid,
          extraattributes = Map("accessToken" -> token)
        )
        When("the current login user id is resolved")
        val currentuserid = ComponentFactory.currentLoggedInUserId()(using authenticatedctx)
        Then("the expected behavior is observed")
        currentuserid.toOption shouldBe Some(userid)
      }

      "load user account aggregate with its user profile" in {
        Given("the scenario preconditions are established")
        val component = _component()
        val ownerprincipalid = "aggregate_owner"
        val ownerctx = ExecutionContext.withSecurityContext(component.logic.executionContext(), _security_context(ownerprincipalid))
        given ExecutionContext = ownerctx
        val userid = _user_account_id("aggregate_profile")
        _seed_user_account(userid, ownerprincipalid, "aggregate-profile@example.com").toOption.isDefined shouldBe true
        _seed_user_profile(userid, ownerprincipalid).toOption.isDefined shouldBe true

        When("the behavior under test is executed")
        val result = _execute_request(
          component,
          ownerctx,
          Request.ofService(
            "aggregate",
            "loadUserAccount",
            properties = List(Property("id", userid.print, None))
          )
        )
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "load user profile view" in {
        Given("the scenario preconditions are established")
        val component = _component()
        val ownerprincipalid = "view_owner"
        val managerctx = ExecutionContext.withSecurityContext(
          component.logic.executionContext(),
          _security_context("manager_principal", privilege = SecurityContext.Privilege.ApplicationContentManager)
        )
        given ExecutionContext = managerctx
        val userid = _user_account_id("view_profile")
        val profileid = _user_profile_id("view_profile")
        _seed_user_account(userid, ownerprincipalid, "view-profile@example.com").toOption.isDefined shouldBe true
        _seed_user_profile(userid, ownerprincipalid, Some(profileid)).toOption.isDefined shouldBe true

        When("the behavior under test is executed")
        val result = _execute_request(
          component,
          managerctx,
          Request.ofService(
            "view",
            "loadUserProfile",
            properties = List(Property("id", profileid.print, None))
          )
        )
        Then("the profile view request succeeds")
        result.toOption.isDefined shouldBe true
        When("the returned profile view is inspected")
        val response = result.toOption.get.asInstanceOf[RecordResponse].record
        val identitypresentation = ComponentFactory.normalizeDataStoreRecord(
          response.getRecord("identityPresentation").getOrElse(fail("identityPresentation missing"))
        )
        Then("the profile view exposes its identity presentation")
        identitypresentation.getString("displayName") shouldBe Some("Integration User")
        identitypresentation.getString("nickname") shouldBe Some("integ-user")
        identitypresentation.getString("avatarUrl") shouldBe Some("https://example.com/avatar/integration-user.png")
      }

    }
    "sessions, token rotation, and logout" which {
      "logout should revoke only the current session pair" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "logout_current_owner"
        val userid = _user_account_id("logout_current")
        val currentaccesstoken = "access-token-current"
        val currentrefreshtoken = "refresh-token-current"
        val otheraccesstoken = "access-token-other"
        val otherrefreshtoken = "refresh-token-other"
        _seed_user_account(userid, ownerprincipalid, "logout-current@example.com").toOption.isDefined shouldBe true
        val currentrefreshid = _seed_refresh_session(userid, ownerprincipalid, currentrefreshtoken).toOption.get
        _seed_access_session(userid, ownerprincipalid, currentaccesstoken, Some(currentrefreshid)).toOption.isDefined shouldBe true
        _seed_refresh_session(userid, ownerprincipalid, otherrefreshtoken).toOption.isDefined shouldBe true
        _seed_access_session(userid, ownerprincipalid, otheraccesstoken, None).toOption.isDefined shouldBe true

        val authenticatedctx = _with_security(
          fixture,
          ownerprincipalid,
          extraattributes = Map(
            "accessToken" -> currentaccesstoken,
            "refreshToken" -> currentrefreshtoken
          )
        )
        When("the behavior under test is executed")
        val result = _execute_request(
          component,
          authenticatedctx,
          Request.ofService(
            "User",
            "logout",
            properties = List(Property("userAccountId", userid.print, None))
          )
        )
        Then("the logout request succeeds")
        result.toOption.isDefined shouldBe true

        When("the persisted current session pairs are inspected")
        val refreshcid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(RefreshSessionQuery.collectionId).toOption.get
        val refreshrecords = _stored_records(RefreshSessionQuery.collectionId)
        val revokedrefreshcount = refreshrecords.count(r => r.getString("userAccountId").contains(userid.print) && r.getString("revokedAt").nonEmpty)
        Then("only the current session pair is revoked")
        revokedrefreshcount shouldBe 1
        val activerefreshcount = refreshrecords.count(r => r.getString("userAccountId").contains(userid.print) && r.getString("revokedAt").isEmpty)
        activerefreshcount shouldBe 1

        When("the persisted current access sessions are inspected")
        val accesscid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId).toOption.get
        val accessrecords = _stored_records(AccessSessionQuery.collectionId)
        val revokedaccesscount = accessrecords.count(r => r.getString("userAccountId").contains(userid.print) && r.getString("revokedAt").nonEmpty)
        val activeaccesscount = accessrecords.count(r => r.getString("userAccountId").contains(userid.print) && r.getString("revokedAt").isEmpty)
        Then("the current access session pair is revoked consistently")
        revokedaccesscount shouldBe 1
        activeaccesscount shouldBe 1
      }

      "logout should resolve an AuthenticationResult canonical session context without an access token" in {
        Given("an issued access session and its canonical AuthenticationResult session context")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val publicprincipalid = "logout_session_context"
        val userid = _user_account_id(publicprincipalid)
        val accesstoken = "access-token-session-context"
        val refreshtoken = "refresh-token-session-context"
        _seed_user_account(userid, publicprincipalid, "logout-session-context@example.com").toOption.isDefined shouldBe true
        val refreshid = _seed_refresh_session(userid, publicprincipalid, refreshtoken).toOption.get
        val accessid = _seed_access_session(userid, publicprincipalid, accesstoken, Some(refreshid)).toOption.get
        val canonicalsessionid = ComponentFactory.sessionIdValue(accessid)

        When("the canonical public session ID is authenticated")
        val authenticated = ComponentFactory.authenticateSessionId(canonicalsessionid).toOption.get
        val sessioncontext = authenticated.session.getOrElse(fail("authentication result is missing SessionContext"))

        And("CML logout receives the generated context without an accessToken attribute")
        val authenticatedctx = fixture.contextfor(
          _security_context(
            publicprincipalid,
            withaccesstoken = false,
            session = Some(sessioncontext)
          )
        )
        val result = _execute_request(
          component,
          authenticatedctx,
          Request.ofService(
            "User",
            "logout",
            properties = List(Property("userAccountId", userid.print, None))
          )
        )

        Then("the canonical session is valid and CML revokes its persisted access session")
        canonicalsessionid.length shouldBe 32
        canonicalsessionid should fullyMatch regex "[0-9a-f]{32}".r
        SessionId.create(canonicalsessionid).toOption should not be empty
        authenticated.attributes.keySet should not contain "accessToken"
        sessioncontext.attributes.keySet should not contain "accessToken"
        result.toOption.isDefined shouldBe true

        When("the persisted canonical access session is inspected")
        val accesscid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId).toOption.get
        val accessrecords = _stored_records(AccessSessionQuery.collectionId)
        Then("the persisted canonical access session is revoked")
        accessrecords.find(_.getString("id").contains(accessid.print)).flatMap(_.getString("revokedAt")) should not be empty
      }

      "authenticate the matching canonical session through the direct EntityStore path" in {
        Given("two stored access sessions in a datastore that rejects access-session empty scans")
        val datastore = new ScanRejectingAccessSessionDataStore(DataStore.inMemorySearchable())
        val fixture = _fixture(datastore)
        given ExecutionContext = fixture.executioncontext
        val firstuserid = _user_account_id("canonical_first")
        val seconduserid = _user_account_id("canonical_second")
        _seed_user_account(firstuserid, "canonical_first", "canonical-first@example.com").toOption.isDefined shouldBe true
        _seed_user_account(seconduserid, "canonical_second", "canonical-second@example.com").toOption.isDefined shouldBe true
        val firstaccessid = _seed_access_session(firstuserid, "canonical_first", "canonical-first-token").toOption.get
        val secondaccessid = _seed_access_session(seconduserid, "canonical_second", "canonical-second-token").toOption.get

        When("the second entropy-only canonical session ID is authenticated")
        val authenticated = ComponentFactory.authenticateSessionId(ComponentFactory.sessionIdValue(secondaccessid))

        Then("the direct lookup selects only the matching session without an AccessSession empty scan")
        authenticated.toOption.map(_.attributes.get("userAccountId")) shouldBe Some(Some(seconduserid.print))
        ComponentFactory.sessionIdValue(firstaccessid) should not be ComponentFactory.sessionIdValue(secondaccessid)
        datastore.accessSessionEmptySearches shouldBe 0
      }

      "accept legacy full EntityId session references for authentication and logout" in {
        Given("a persisted access session addressed by its historical full EntityId")
        val fixture = _fixture()
        given ExecutionContext = fixture.executioncontext
        val userid = _user_account_id("legacy_session")
        _seed_user_account(userid, "legacy_session", "legacy-session@example.com").toOption.isDefined shouldBe true
        val accessid = _seed_access_session(userid, "legacy_session", "legacy-session-token").toOption.get

        When("the legacy reference is authenticated and then logged out")
        val authenticated = ComponentFactory.authenticateSessionId(accessid.print)
        val loggedout = ComponentFactory.logoutSessionId(accessid.print)

        Then("both compatibility operations resolve the session before canonical-length validation")
        accessid.print.length should be > SessionId.LENGTH_MAX
        authenticated.toOption.map(_.attributes.get("userAccountId")) shouldBe Some(Some(userid.print))
        loggedout.toOption.flatMap(_.sessionId) shouldBe Some(ComponentFactory.sessionIdValue(accessid))
      }

      "generate distinct purpose-scoped session IDs and bearer tokens" in {
        Given("the active test ExecutionContext ID generator")
        val fixture = _fixture()
        given ExecutionContext = fixture.executioncontext

        When("access and refresh session material is generated")
        val firstaccessid = ComponentFactory.generateSessionEntityId(AccessSessionQuery.collectionId)
        val secondaccessid = ComponentFactory.generateSessionEntityId(AccessSessionQuery.collectionId)
        val refreshid = ComponentFactory.generateSessionEntityId(RefreshSessionQuery.collectionId)
        val accesstoken = ComponentFactory.generateToken("user-account.access-session-token")
        val refreshtoken = ComponentFactory.generateToken("user-account.refresh-session-token")

        Then("each generated public ID and bearer token has separate purpose-scoped entropy")
        ComponentFactory.sessionIdValue(firstaccessid) should not be ComponentFactory.sessionIdValue(secondaccessid)
        ComponentFactory.sessionIdValue(firstaccessid) should fullyMatch regex "[0-9a-f]{32}".r
        ComponentFactory.sessionIdValue(secondaccessid) should fullyMatch regex "[0-9a-f]{32}".r
        ComponentFactory.sessionIdValue(refreshid) should fullyMatch regex "[0-9a-f]{32}".r
        firstaccessid.timestamp shouldBe Some(java.time.Instant.EPOCH)
        secondaccessid.timestamp shouldBe Some(java.time.Instant.EPOCH)
        refreshid.timestamp shouldBe Some(java.time.Instant.EPOCH)
        firstaccessid.collection shouldBe AccessSessionQuery.collectionId
        refreshid.collection shouldBe RefreshSessionQuery.collectionId
        ComponentFactory.sessionIdValue(firstaccessid) shouldBe firstaccessid.entropy.get
        ComponentFactory.sessionIdValue(refreshid) shouldBe refreshid.entropy.get
        accesstoken should not be refreshtoken
        accesstoken should fullyMatch regex "[0-9a-f]{32}".r
        refreshtoken should fullyMatch regex "[0-9a-f]{32}".r
      }

      "logoutAll should revoke all session pairs for the account" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "logout_all_owner"
        val userid = _user_account_id("logout_all")
        val currentaccesstoken = "access-token-all-current"
        val currentrefreshtoken = "refresh-token-all-current"
        _seed_user_account(userid, ownerprincipalid, "logout-all@example.com").toOption.isDefined shouldBe true
        val refreshid1 = _seed_refresh_session(userid, ownerprincipalid, currentrefreshtoken).toOption.get
        _seed_access_session(userid, ownerprincipalid, currentaccesstoken, Some(refreshid1)).toOption.isDefined shouldBe true
        _seed_refresh_session(userid, ownerprincipalid, "refresh-token-all-other").toOption.isDefined shouldBe true
        _seed_access_session(userid, ownerprincipalid, "access-token-all-other", None).toOption.isDefined shouldBe true

        val authenticatedctx = _with_security(
          fixture,
          ownerprincipalid,
          extraattributes = Map(
            "accessToken" -> currentaccesstoken,
            "refreshToken" -> currentrefreshtoken
          )
        )
        When("the behavior under test is executed")
        val result = _execute_request(
          component,
          authenticatedctx,
          Request.ofService(
            "User",
            "logoutAll",
            properties = List(Property("userAccountId", userid.print, None))
          )
        )
        Then("the logoutAll request succeeds")
        result.toOption.isDefined shouldBe true

        When("all persisted session pairs are inspected")
        val refreshcid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(RefreshSessionQuery.collectionId).toOption.get
        val refreshrecords = _stored_records(RefreshSessionQuery.collectionId)
        val activerefreshcount = refreshrecords.count(r => r.getString("userAccountId").contains(userid.print) && r.getString("revokedAt").isEmpty)
        Then("all session pairs are revoked")
        activerefreshcount shouldBe 0

        When("all persisted access sessions are inspected")
        val accesscid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId).toOption.get
        val accessrecords = _stored_records(AccessSessionQuery.collectionId)
        val activeaccesscount = accessrecords.count(r => r.getString("userAccountId").contains(userid.print) && r.getString("revokedAt").isEmpty)
        Then("all persisted access sessions are revoked")
        activeaccesscount shouldBe 0
      }

      "rotate refresh token and issue a new token pair" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "refresh_owner"
        val userid = _user_account_id("refresh_pair")
        val refreshtoken = "refresh-token-owner"
        _seed_user_account(userid, ownerprincipalid, "refresh@example.com").toOption.isDefined shouldBe true
        val originalrefreshid = _seed_refresh_session(userid, ownerprincipalid, refreshtoken).toOption.get

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        When("the behavior under test is executed")
        val result = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "refreshAccessToken",
            properties = List(Property("refreshToken", refreshtoken, None))
          )
        )
        withClue(result.fold(_.toString, _ => "success")) {
          Then("the refresh request succeeds")
          result.toOption.isDefined shouldBe true
        }
        When("the rotated token pair is inspected")
        val response = result.toOption.get.asInstanceOf[RecordResponse].record
        val cid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(RefreshSessionQuery.collectionId).toOption.get
        val records = _stored_records(RefreshSessionQuery.collectionId)
        val previous = records.find(_.getString("id").contains(originalrefreshid.print)).get
        Then("the rotated token pair replaces the previous refresh state")
        response.getString("accessToken") should not be empty
        response.getString("refreshToken") should not be empty
        response.getString("refreshToken") should not be Some(refreshtoken)
        previous.getString("rotatedAt") should not be empty
        previous.getString("successorSessionId") should not be empty
        records.count(_.getString("userAccountId").contains(userid.print)) shouldBe 2
        _check_authenticated_wire(response, userid.print, None)
      }

      "detect refresh token reuse and revoke remaining sessions" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "refresh_reuse_owner"
        val userid = _user_account_id("refresh_reuse")
        val refreshtoken = "refresh-token-reuse"
        _seed_user_account(userid, ownerprincipalid, "reuse@example.com").toOption.isDefined shouldBe true
        _seed_refresh_session(userid, ownerprincipalid, refreshtoken).toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )

        When("the behavior under test is executed")
        val first = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "refreshAccessToken",
            properties = List(Property("refreshToken", refreshtoken, None))
          )
        )
        withClue(first.fold(_.toString, _ => "success")) {
          Then("the first refresh succeeds")
          first.toOption.isDefined shouldBe true
        }

        When("the same refresh token is reused")
        val second = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "refreshAccessToken",
            properties = List(Property("refreshToken", refreshtoken, None))
          )
        )
        Then("the reused refresh token is rejected")
        second.toOption.isDefined shouldBe false

        When("the remaining persisted sessions are inspected")
        val refreshcid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(RefreshSessionQuery.collectionId).toOption.get
        val refreshrecords = _stored_records(RefreshSessionQuery.collectionId)
        val activerefreshcount = refreshrecords
          .count(r => r.getString("userAccountId").contains(userid.print) && r.getString("revokedAt").isEmpty)
        Then("the reused token revokes the remaining sessions")
        activerefreshcount shouldBe 0

        When("the remaining persisted access sessions are inspected")
        val accesscid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId).toOption.get
        val accessrecords = _stored_records(AccessSessionQuery.collectionId)
        val activeaccesscount = accessrecords
          .count(r => r.getString("userAccountId").contains(userid.print) && r.getString("revokedAt").isEmpty)
        Then("the access session is revoked as well")
        activeaccesscount shouldBe 0
      }

    }
    "debug authentication and runtime configuration" which {
      "release acquired SQL stores on repeated, nested and unsuccessful authentication while restoring the borrowed binding" in {
        Given("a configured SQL account store, an existing federated account and a borrowed caller binding")
        val work = java.nio.file.Path.of("target", "user-account-authentication-resource-spec")
        java.nio.file.Files.createDirectories(work)
        val path = java.nio.file.Files.createTempFile(work, "authentication-", ".sqlite")
        val borrowed = SqlDataStore.sqlite(path.toAbsolutePath.toString, config = SqlDataStore.Config(normalizeColumnNames = true))
        val fixture = _fixture(borrowed)
        given ExecutionContext = fixture.executioncontext
        val space = summon[ExecutionContext].dataStoreSpace
        space.bindDataStore(borrowed)
        val original = space.captureBinding()
        val userid = _user_account_id("resource_account")
        val identity = VerifiedFederatedIdentity.create("google", "resource-subject").TAKE
        _seed_user_account(userid, "resource_owner", "resource@example.com").toOption.isDefined shouldBe true
        ComponentFactory.linkFederatedIdentity(userid, identity).toOption.isDefined shouldBe true
        val collection = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(UserAccountQuery.collectionId).TAKE
        val entry = summon[ExecutionContext].entityStoreSpace.dataStoreEntryId(userid).TAKE
        var captured = Vector.empty[SqlDataStore]
        var mode = "success"
        val configuration = Configuration(Map(
          "textus.datastore.kind" -> ConfigurationValue.StringValue("sqlite"),
          "textus.datastore.path" -> ConfigurationValue.StringValue(path.toAbsolutePath.toString),
          "textus.datastore.sqlite.normalize-column-names" -> ConfigurationValue.StringValue("true"),
          "textus.user-account.auth.federation.enabled" -> ConfigurationValue.StringValue("true"),
          "textus.user-account.auth.federation.providers" -> ConfigurationValue.StringValue("google")
        ))
        val component = _component(new ComponentFactory {
          override def federatedAuthenticationAdapters: Vector[FederatedAuthenticationAdapter] = Vector(
            new FederatedAuthenticationAdapter {
              val provider: String = "google"
              def authenticate(request: AuthenticationRequest)(using ctx: ExecutionContext): org.goldenport.Consequence[VerifiedFederatedIdentity] = {
                captured = captured :+ ctx.dataStoreSpace.dataStore(collection).TAKE.asInstanceOf[SqlDataStore]
                mode match {
                  case "failure" => org.goldenport.Consequence.securityAuthenticationRequired("Resource probe rejected the assertion.")
                  case "throw" => throw new IllegalStateException("Resource probe interrupted the assertion.")
                  case _ => org.goldenport.Consequence.success(identity)
                }
              }
            }
          )
        }, configuration)
        val provider = component.authenticationProviders.head
        val request = AuthenticationRequest(Map("federation.provider" -> "google", "federation.assertion" -> "resource-proof"))
        try {
          Vector("success", "nested", "success", "failure", "throw").foreach { scenario =>
            mode = scenario
            When("the provider completes a direct or nested call, returns a failure or throws")
            val result = if (scenario == "nested") provider.currentSession(request) else provider.authenticate(request)
            Then("the original binding is restored and remains usable")
            space.captureBinding() shouldBe original
            borrowed.load(collection, entry).toOption.flatten.isDefined shouldBe true
            if (scenario == "failure" || scenario == "throw")
              result.toOption shouldBe empty
            else
              result.toOption.flatten.isDefined shouldBe true
            And("the SQL store observed inside the adapter is closed after its owning call")
            captured should not be empty
            captured.last.load(collection, entry).toOption shouldBe empty
            captured.last should not be theSameInstanceAs(borrowed)
          }
          captured should have size 5
        } finally {
          space.clearBoundDataStore()
          borrowed.closeC().TAKE
          java.nio.file.Files.deleteIfExists(path)
        }
      }

      "authenticate through authentication-provider local login and restore the same session id" in {
        Given("an active account with local credentials and session-display preferences")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val userid = _user_account_id("provider_login")
        _seed_user_account(userid, "provider_owner", "provider-login@example.com", locale = Some("ja-JP"), timezone = Some("Asia/Tokyo")).toOption.isDefined shouldBe true
        _seed_credential(userid, "provider_owner", "secret").toOption.isDefined shouldBe true

        When("the authentication provider performs local login")
        val provider = component.authenticationProviders.head
        val login = provider.login(AuthenticationRequest(Map(
          "username" -> "provider-login@example.com",
          "password" -> "secret"
        )))

        Then("the authentication provider login succeeds")
        login.toOption.flatten should not be empty
        When("the normalized login result is inspected")
        val authenticated = login.toOption.flatten.get
        val sessionid = authenticated.session.flatMap(_.sessionId).getOrElse(fail("session id missing"))
        val refreshsessionid = authenticated.session.flatMap(_.refreshSessionId).getOrElse(fail("refresh session id missing"))
        Then("the normalized result exposes a token-redacted access session linked to refresh state")
        authenticated.attributes.get("accessToken") shouldBe empty
        authenticated.attributes.get("refreshToken") shouldBe empty
        authenticated.attributes.get("locale") shouldBe Some("ja-JP")
        authenticated.attributes.get("timeZone") shouldBe Some("Asia/Tokyo")
        authenticated.session.flatMap(_.tokenKind) shouldBe Some("access")
        authenticated.session.flatMap(_.attributes.get("locale")) shouldBe Some("ja-JP")
        authenticated.session.flatMap(_.attributes.get("timeZone")) shouldBe Some("Asia/Tokyo")

        When("the persisted access and refresh sessions are inspected")
        val accesscid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId).toOption.get
        val accessrecords = _stored_records(AccessSessionQuery.collectionId)
        val accesssession = accessrecords.find(record =>
          record.getAsC[EntityId]("id").toOption.flatten.exists(id => ComponentFactory.sessionIdValue(id) == sessionid)
        ).getOrElse(fail("issued access session missing"))
        Then("the persisted access and refresh sessions form one active pair for the account")
        accesssession.getString("userAccountId") shouldBe Some(userid.print)
        accesssession.getString("refreshSessionId").flatMap(EntityId.parse(_).toOption.map(ComponentFactory.sessionIdValue)) shouldBe Some(refreshsessionid)
        accesssession.getString("revokedAt") shouldBe empty

        When("the persisted refresh session is inspected")
        val refreshcid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(RefreshSessionQuery.collectionId).toOption.get
        val refreshrecords = _stored_records(RefreshSessionQuery.collectionId)
        val refreshsession = refreshrecords.find(record =>
          record.getAsC[EntityId]("id").toOption.flatten.exists(id => ComponentFactory.sessionIdValue(id) == refreshsessionid)
        ).getOrElse(fail("issued refresh session missing"))
        Then("the persisted refresh session is active for the account")
        refreshsession.getString("userAccountId") shouldBe Some(userid.print)
        refreshsession.getString("revokedAt") shouldBe empty

        When("the provider restores the access session by its standard session identifier")
        val restored = provider.authenticate(AuthenticationRequest(Map(
          "x-textus-session" -> sessionid
        )))

        Then("the restored result preserves the same linked session pair")
        restored.toOption.flatten should not be empty
        restored.toOption.flatten.get.principalId.value shouldBe userid.parts.entropy
        restored.toOption.flatten.get.principalId.value.length should be <= 64
        restored.toOption.flatten.get.attributes.get("userAccountId") shouldBe Some(userid.print)
        restored.toOption.flatten.get.attributes.get("locale") shouldBe Some("ja-JP")
        restored.toOption.flatten.get.attributes.get("timeZone") shouldBe Some("Asia/Tokyo")
        restored.toOption.flatten.get.session.flatMap(_.sessionId) shouldBe Some(sessionid)
        restored.toOption.flatten.get.session.flatMap(_.refreshSessionId) shouldBe Some(refreshsessionid)
      }

      "seed debug account only when debug auth is enabled" in {
        Given("the scenario preconditions are established")
        ComponentFactory.resetEphemeralSecurityStateForTest()
        val component = _component(_debug_auth_nested_configuration(
          seed = true,
          autologin = false,
          loginname = "debug-seed-test",
          email = "debug-seed-test@example.com",
          password = "debug-seed-password"
        ))
        given ExecutionContext = component.logic.executionContext()
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val login = provider.login(AuthenticationRequest(Map(
          "username" -> "debug-seed-test",
          "password" -> "debug-seed-password"
        )))

        Then("the expected behavior is observed")
        login.toOption.flatten should not be empty
        login.toOption.flatten.get.attributes.get("loginName") shouldBe Some("debug-seed-test")
        login.toOption.flatten.get.session.flatMap(_.sessionId) should not be empty
      }

      "seed debug account after collection bootstrap" in {
        Given("the scenario preconditions are established")
        ComponentFactory.resetEphemeralSecurityStateForTest()
        val component = _bootstrapped_component(_debug_auth_nested_configuration(
          seed = true,
          autologin = false,
          loginname = "debug-bootstrap-test",
          email = "debug-bootstrap-test@example.com",
          password = "debug-bootstrap-password"
        ))
        given ExecutionContext = component.logic.executionContext()
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val login = provider.login(AuthenticationRequest(Map(
          "username" -> "debug-bootstrap-test",
          "password" -> "debug-bootstrap-password"
        )))

        Then("the expected behavior is observed")
        login.toOption.flatten should not be empty
        login.toOption.flatten.get.attributes.get("loginName") shouldBe Some("debug-bootstrap-test")
      }

      "keep an existing debug user credential unchanged" in {
        Given("the scenario preconditions are established")
        ComponentFactory.resetEphemeralSecurityStateForTest()
        val component = _bootstrapped_component(_debug_auth_nested_configuration(
          seed = true,
          autologin = false,
          loginname = "debug-existing-test",
          email = "debug-existing-test@example.com",
          password = "debug-new-password"
        ))
        given ExecutionContext = component.logic.executionContext()
        val userid = _user_account_id("debug_existing")
        _seed_user_account(
          userid,
          "debug_existing_owner",
          "debug-existing-test@example.com",
          loginname = Some("debug-existing-test")
        ).toOption.isDefined shouldBe true
        _seed_credential(userid, "debug_existing_owner", "debug-old-password").toOption.isDefined shouldBe true
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val oldlogin = provider.login(AuthenticationRequest(Map(
          "username" -> "debug-existing-test",
          "password" -> "debug-old-password"
        )))
        val newlogin = provider.login(AuthenticationRequest(Map(
          "username" -> "debug-existing-test",
          "password" -> "debug-new-password"
        )))

        Then("the expected behavior is observed")
        oldlogin.toOption.flatten should not be empty
        newlogin.toOption.flatten shouldBe empty
      }

      "keep test login disabled without debug auth configuration" in {
        Given("the scenario preconditions are established")
        ComponentFactory.resetEphemeralSecurityStateForTest()
        val component = _component()
        given ExecutionContext = component.logic.executionContext()
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val login = provider.login(AuthenticationRequest(Map(
          "username" -> "test",
          "password" -> "test"
        )))

        Then("the expected behavior is observed")
        login.toOption.flatten shouldBe empty
      }

      "auto-login restores a real debug access session" in {
        Given("the scenario preconditions are established")
        ComponentFactory.resetEphemeralSecurityStateForTest()
        val component = _component(_debug_auth_configuration(
          seed = true,
          autologin = true,
          loginname = "debug-auto-test",
          email = "debug-auto-test@example.com"
        ))
        given ExecutionContext = component.logic.executionContext()
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val current = provider.currentSession(AuthenticationRequest(Map.empty))

        Then("the expected behavior is observed")
        current.toOption.flatten should not be empty
        current.toOption.flatten.get.attributes.get("loginName") shouldBe Some("debug-auto-test")
        current.toOption.flatten.get.session.flatMap(_.sessionId) should not be empty
      }

      "auto-login is allowed in demo mode" in {
        Given("the scenario preconditions are established")
        ComponentFactory.resetEphemeralSecurityStateForTest()
        val component = _component(_debug_auth_configuration(
          seed = true,
          autologin = true,
          operationmode = "demo",
          loginname = "demo",
          email = "demo@example.com"
        ))
        given ExecutionContext = component.logic.executionContext()
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val current = provider.currentSession(AuthenticationRequest(Map.empty))

        Then("the expected behavior is observed")
        current.toOption.flatten should not be empty
        current.toOption.flatten.get.attributes.get("loginName") shouldBe Some("demo")
        current.toOption.flatten.get.session.flatMap(_.sessionId) should not be empty
      }

      "auto-login restores a real debug access session after collection bootstrap" in {
        Given("the scenario preconditions are established")
        ComponentFactory.resetEphemeralSecurityStateForTest()
        val component = _bootstrapped_component(_debug_auth_configuration(
          seed = true,
          autologin = true,
          loginname = "debug-auto-bootstrap-test",
          email = "debug-auto-bootstrap-test@example.com"
        ))
        given ExecutionContext = component.logic.executionContext()
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val current = provider.currentSession(AuthenticationRequest(Map.empty))

        Then("the expected behavior is observed")
        current.toOption.flatten should not be empty
        current.toOption.flatten.get.attributes.get("loginName") shouldBe Some("debug-auto-bootstrap-test")
        current.toOption.flatten.get.session.flatMap(_.sessionId) should not be empty
      }

      "auto-login recovers when a stale browser session cookie is present" in {
        Given("the scenario preconditions are established")
        ComponentFactory.resetEphemeralSecurityStateForTest()
        val component = _component(_debug_auth_configuration(
          seed = true,
          autologin = true,
          loginname = "debug-auto-stale-session-test",
          email = "debug-auto-stale-session-test@example.com"
        ))
        given ExecutionContext = component.logic.executionContext()
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val current = provider.currentSession(AuthenticationRequest(Map(
          "x-textus-session" -> "missing-session"
        )))

        Then("the expected behavior is observed")
        current.toOption.flatten should not be empty
        current.toOption.flatten.get.attributes.get("loginName") shouldBe Some("debug-auto-stale-session-test")
        current.toOption.flatten.get.session.flatMap(_.sessionId) should not be empty
      }

      "reject debug auth in production mode during component initialization" in {
        Given("the scenario preconditions are established")
        ComponentFactory.resetEphemeralSecurityStateForTest()

        When("the behavior under test is executed")
        val thrown = intercept[IllegalArgumentException] {
          _component(_debug_auth_configuration(seed = true, autologin = false, operationmode = "production"))
        }
        Then("the expected behavior is observed")
        thrown.getMessage should include ("textus.debug.auth.enabled")
      }

      "return authentication-provider local-login current session summary from session id" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val userid = _user_account_id("provider_current_session")
        _seed_user_account(
          userid,
          "provider_owner",
          "provider-current@example.com",
          loginname = Some("provider-current-login")
        ).toOption.isDefined shouldBe true
        _seed_credential(userid, "provider_owner", "secret").toOption.isDefined shouldBe true

        val provider = component.authenticationProviders.head
        When("the behavior under test is executed")
        val login = provider.login(AuthenticationRequest(Map(
          "email" -> "provider-current@example.com",
          "password" -> "secret"
        )))
        val sessionid = login.toOption.flatten.flatMap(_.session.flatMap(_.sessionId)).getOrElse(fail("session id missing"))

        val current = provider.currentSession(AuthenticationRequest(Map(
          "x-textus-session" -> sessionid
        )))
        Then("the expected behavior is observed")
        current.toOption.flatten should not be empty
        current.toOption.flatten.get.principalId.value shouldBe userid.parts.entropy
        current.toOption.flatten.get.principalId.value.length should be <= 64
        current.toOption.flatten.get.attributes.get("userAccountId") shouldBe Some(userid.print)
        current.toOption.flatten.get.attributes.get("loginName") shouldBe Some("provider-current-login")
        current.toOption.flatten.get.session.flatMap(_.sessionId) shouldBe Some(sessionid)
      }

      "revoke authentication-provider local-login session on logout so subsequent restore fails" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val userid = _user_account_id("provider_logout")
        _seed_user_account(userid, "provider_owner", "provider-logout@example.com").toOption.isDefined shouldBe true
        _seed_credential(userid, "provider_owner", "secret").toOption.isDefined shouldBe true

        val provider = component.authenticationProviders.head
        When("the behavior under test is executed")
        val sessionid = provider.login(AuthenticationRequest(Map(
          "email" -> "provider-logout@example.com",
          "password" -> "secret"
        ))).toOption.flatten.flatMap(_.session.flatMap(_.sessionId)).getOrElse(fail("session id missing"))

        Then("the logout request preserves the current session identifier")
        provider.logout(AuthenticationRequest(Map(
          "x-textus-session" -> sessionid
        ))).toOption.flatten.flatMap(_.sessionId) shouldBe Some(sessionid)

        When("the revoked session is restored")
        val restored = provider.authenticate(AuthenticationRequest(Map(
          "x-textus-session" -> sessionid
        )))
        Then("the restored session is unavailable")
        restored.toOption.flatten.isDefined shouldBe false
      }

      "treat invalid authentication-provider local-login session deterministically without throwing" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val result = provider.authenticate(AuthenticationRequest(Map(
          "x-textus-session" -> "missing-session"
        )))

        Then("the expected behavior is observed")
        result.toOption shouldBe Some(None)
      }

      "treat invalid authentication-provider local-login current session as anonymous" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val result = provider.currentSession(AuthenticationRequest(Map(
          "x-textus-session" -> "missing-session"
        )))

        Then("the expected behavior is observed")
        result.toOption shouldBe Some(None)
      }

      "treat missing stored authentication-provider local-login current session as anonymous" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val provider = component.authenticationProviders.head
        val sessionid = _access_session_id("missing_stored_current_session").print

        When("the behavior under test is executed")
        val result = provider.currentSession(AuthenticationRequest(Map(
          "x-textus-session" -> sessionid
        )))

        Then("the expected behavior is observed")
        result.toOption shouldBe Some(None)
      }

      "treat invalid authentication-provider local-login logout as already cleared" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val provider = component.authenticationProviders.head

        When("the behavior under test is executed")
        val result = provider.logout(AuthenticationRequest(Map(
          "x-textus-session" -> "missing-session"
        )))

        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
        result.toOption.flatten shouldBe empty
      }

      "rotate internal token state while preserving authentication-provider session id" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val userid = _user_account_id("provider_rotate")
        _seed_user_account(userid, "provider_owner", "provider-rotate@example.com").toOption.isDefined shouldBe true
        val refreshid = _seed_refresh_session(userid, "provider_owner", "refresh-token-provider").toOption.get
        val accessid = _seed_access_session(userid, "provider_owner", "access-token-provider", Some(refreshid)).toOption.get

        val accesscid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId).toOption.get
        val accessdsid = summon[ExecutionContext].entityStoreSpace.dataStoreEntryId(accessid).toOption.get
        val accessdatastore = summon[ExecutionContext].dataStoreSpace.dataStore(accesscid).toOption.get
        accessdatastore.update(
          accesscid,
          accessdsid,
          _native_changes(accessid, AccessSessionUpdateEntity.createC(
            Record.dataAuto("expiresAt" -> "2026-04-01T00:00:00Z")
          ).TAKE)
        ).toOption.isDefined shouldBe true

        val provider = component.authenticationProviders.head
        val publicaccessid = ComponentFactory.sessionIdValue(accessid)
        When("the behavior under test is executed")
        val restored = provider.authenticate(AuthenticationRequest(Map(
          "x-textus-session" -> publicaccessid
        )))
        Then("the provider restores the rotated session")
        restored.toOption.flatten should not be empty
        restored.toOption.flatten.get.session.flatMap(_.sessionId) shouldBe Some(publicaccessid)

        When("the rotated session records are inspected")
        val refreshcid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(RefreshSessionQuery.collectionId).toOption.get
        val refreshrecords = _stored_records(RefreshSessionQuery.collectionId)
        val previous = refreshrecords.find(_.getString("id").contains(refreshid.print)).getOrElse(fail("previous refresh missing"))
        Then("the rotated refresh state is persisted")
        previous.getString("rotatedAt") should not be empty
        previous.getString("successorSessionId") should not be empty

        When("the rotated access record is inspected")
        val rotatedaccess = _stored_record(accessid)
          .getOrElse(fail("rotated access missing"))
        Then("the rotated access record is active with a new refresh link")
        rotatedaccess.getString("refreshSessionId") should not be Some(refreshid.print)
        rotatedaccess.getString("revokedAt") shouldBe empty
      }

    }
    "lookup, authorization, and verification lifecycle" which {
      "persist login-like patch after raw entity lookup under owner context without access token" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_patch")
        _seed_user_account(userid, ownerprincipalid, "integration@example.com").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        val action = ProbeEntityPatchAction(userid)
        val call = action.createCall(ActionCall.Core(action, anonymousctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "persist current login-like typed load and working-set side effect path" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_workingset")
        _seed_user_account(userid, ownerprincipalid, "integration@example.com").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        val action = ProbeWorkingSetUpsertAction(userid)
        val call = action.createCall(ActionCall.Core(action, anonymousctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "persist login-like working-set put plus login-shaped response" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_shape")
        _seed_user_account(userid, ownerprincipalid, "integration@example.com").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        val action = ProbeLoginWorkingSetOnlyAction(userid)
        val call = action.createCall(ActionCall.Core(action, anonymousctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "persist combined login side effects outside the real login operation path" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_side_effects")
        _seed_user_account(userid, ownerprincipalid, "integration@example.com").toOption.isDefined shouldBe true

        val managerctx = _with_security(
          fixture,
          ownerprincipalid,
          privilege = SecurityContext.Privilege.ApplicationContentManager
        )
        val action = ProbeLoginSideEffectsAction(userid)
        val call = action.createCall(ActionCall.Core(action, managerctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "keep working when only raw user lookup is included in a procedure probe action" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_probe_user_proc")
        _seed_user_account(userid, ownerprincipalid, "integration-user-proc@example.com").toOption.isDefined shouldBe true
        _seed_credential(userid, ownerprincipalid, "secret").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        val action = ProbeRawUserLookupProcedureAction("integration-user-proc@example.com")
        val call = action.createCall(ActionCall.Core(action, anonymousctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "keep working when only raw user lookup is included in a probe action" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_probe_user_only")
        _seed_user_account(userid, ownerprincipalid, "integration-user-only@example.com").toOption.isDefined shouldBe true
        _seed_credential(userid, ownerprincipalid, "secret").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        val action = ProbeRawUserLookupLoginAction("integration-user-only@example.com")
        val call = action.createCall(ActionCall.Core(action, anonymousctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "show recovered entity id from raw user lookup record" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_probe_id_compare")
        _seed_user_account(userid, ownerprincipalid, "integration-id-compare@example.com").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        val action = ProbeCompareRecoveredUserIdAction(userid, "integration-id-compare@example.com")
        val call = action.createCall(ActionCall.Core(action, anonymousctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "show raw user-account search records before typed lookup" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_probe_dump")
        _seed_user_account(userid, ownerprincipalid, "integration-dump@example.com").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        val action = ProbeDumpRawUserRecordsAction("integration-dump@example.com")
        val call = action.createCall(ActionCall.Core(action, anonymousctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "surface current duplicate failure when only typed user load is included in a probe action" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_probe_typed_load")
        _seed_user_account(userid, ownerprincipalid, "integration-typed-load@example.com").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        val action = ProbeTypedUserLoadAction(userid)
        val call = action.createCall(ActionCall.Core(action, anonymousctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "persist entity update in a raw lookup probe action under owner context without access token" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("login_probe_raw")
        _seed_user_account(userid, ownerprincipalid, "integration-raw@example.com").toOption.isDefined shouldBe true
        _seed_credential(userid, ownerprincipalid, "secret").toOption.isDefined shouldBe true

        val anonymousctx = _with_security(
          fixture,
          ownerprincipalid,
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )
        val action = ProbeRawLookupLoginAction("integration-raw@example.com", "secret")
        val call = action.createCall(ActionCall.Core(action, anonymousctx, Some(component), None))
        When("the behavior under test is executed")
        val result = component.actionEngine.execute(call)
        Then("the expected behavior is observed")
        result.toOption.isDefined shouldBe true
      }

      "persist verification updates through actual component operations" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        given ExecutionContext = fixture.executioncontext
        val ownerprincipalid = "integration_owner"
        val userid = _user_account_id("integration")
        _seed_user_account(
          userid,
          ownerprincipalid,
          "integration@example.com",
          phonenumber = Some("+819012345678")
        ).toOption.isDefined shouldBe true
        _seed_credential(userid, ownerprincipalid, "secret").toOption.isDefined shouldBe true

        val authenticatedctx = _with_security(fixture, userid.print)
        ComponentFactory.addLoggedInUserForTest(userid)(using authenticatedctx).toOption.isDefined shouldBe true
        When("email verification is executed")
        val emailverification = _execute_request(
          component,
          authenticatedctx,
          Request.ofService(
            "User",
            "verifyMyEmail",
            properties = List(
              Property("proofToken", "email-proof", None)
            )
          )
        )
        Then("email verification succeeds")
        emailverification.toOption.isDefined shouldBe true

        When("phone verification is executed")
        val phoneverification = _execute_request(
          component,
          authenticatedctx,
          Request.ofService(
            "User",
            "verifyMyPhone",
            properties = List(
              Property("phoneNumber", "+819012345678", None),
              Property("proofToken", "phone-proof", None)
            )
          )
        )
        Then("phone verification succeeds")
        phoneverification.toOption.isDefined shouldBe true

        When("the verified account record is loaded")
        val cid = fixture.executioncontext.entityStoreSpace.dataStoreCollection(userid).toOption.get
        val dsid = fixture.executioncontext.entityStoreSpace.dataStoreEntryId(userid).toOption.get
        val datastore = fixture.executioncontext.dataStoreSpace.dataStore(cid).toOption.get
        val stored = _stored_record(userid)
        withClue(s"stored=${stored.map(_.fields.map(f => f.key -> f.value).toVector)}") {
          Then("the expected behavior is observed")
          stored.flatMap(_.getAny("emailVerifiedAt")) should not be empty
          stored.flatMap(_.getAny("phoneVerifiedAt")) should not be empty
          stored.flatMap(_.getString("phoneNumber")) shouldBe Some("+819012345678")
          stored.flatMap(_.getAny("lastLoginAt")) shouldBe empty
        }
      }

      "reject email verification when the current account email is already verified" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        val userid = _user_account_id("already_verified_email")
        val ownerprincipalid = "already_verified_owner"
        given ExecutionContext = fixture.contextfor(_security_context(ownerprincipalid))
        _seed_user_account(
          userid,
          ownerprincipalid,
          "already-verified-email@example.com",
          emailverifiedat = Some(java.time.Instant.parse("2026-04-08T00:00:00Z"))
        ).toOption.isDefined shouldBe true

        val authenticatedctx = _with_security(fixture, userid.print)
        ComponentFactory.addLoggedInUserForTest(userid)(using authenticatedctx).toOption.isDefined shouldBe true

        When("the behavior under test is executed")
        val result = _execute_request(
          component,
          authenticatedctx,
          Request.ofService(
            "User",
            "verifyMyEmail",
            properties = List(
              Property("proofToken", "email-proof", None)
            )
          )
        )
        Then("the expected behavior is observed")
        result.toOption shouldBe empty
        result.toString.toLowerCase(java.util.Locale.ROOT) should include("already verified")
      }

      "reject phone verification when the current account does not have a stored phone number" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        val userid = _user_account_id("missing_phone")
        val ownerprincipalid = "missing_phone_owner"
        given ExecutionContext = fixture.contextfor(_security_context(ownerprincipalid))
        _seed_user_account(userid, ownerprincipalid, "missing-phone@example.com").toOption.isDefined shouldBe true

        val authenticatedctx = _with_security(fixture, userid.print)
        ComponentFactory.addLoggedInUserForTest(userid)(using authenticatedctx).toOption.isDefined shouldBe true

        When("the behavior under test is executed")
        val result = _execute_request(
          component,
          authenticatedctx,
          Request.ofService(
            "User",
            "verifyMyPhone",
            properties = List(
              Property("phoneNumber", "+819012345678", None),
              Property("proofToken", "phone-proof", None)
            )
          )
        )
        Then("the expected behavior is observed")
        result.toOption shouldBe empty
        result.toString.toLowerCase(java.util.Locale.ROOT) should include("does not have an sms contact")
      }

      "reject phone verification when the requested phone number does not match the current account" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        val userid = _user_account_id("phone_mismatch")
        val ownerprincipalid = "phone_mismatch_owner"
        given ExecutionContext = fixture.contextfor(_security_context(ownerprincipalid))
        _seed_user_account(
          userid,
          ownerprincipalid,
          "phone-mismatch@example.com",
          phonenumber = Some("+819000000000")
        ).toOption.isDefined shouldBe true

        val authenticatedctx = _with_security(fixture, userid.print)
        ComponentFactory.addLoggedInUserForTest(userid)(using authenticatedctx).toOption.isDefined shouldBe true

        When("the behavior under test is executed")
        val result = _execute_request(
          component,
          authenticatedctx,
          Request.ofService(
            "User",
            "verifyMyPhone",
            properties = List(
              Property("phoneNumber", "+819012345678", None),
              Property("proofToken", "phone-proof", None)
            )
          )
        )
        Then("the expected behavior is observed")
        result.toOption shouldBe empty
        result.toString.toLowerCase(java.util.Locale.ROOT) should include("does not match")
      }

      "persist suspension details through actual status update operations" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        val managerctx = _with_security(
          fixture,
          SecurityContext.Privilege.ApplicationContentManager.principalId.value,
          privilege = SecurityContext.Privilege.ApplicationContentManager
        )
        given ExecutionContext = managerctx
        val userid = _user_account_id("suspend_restore")
        val accesstoken = "suspend-restore-access-token"
        val refreshtoken = "suspend-restore-refresh-token"
        _seed_user_account(userid, "integration_owner", "suspend-restore@example.com").toOption.isDefined shouldBe true
        val refreshid = _seed_refresh_session(userid, "integration_owner", refreshtoken).toOption.get
        _seed_access_session(userid, "integration_owner", accesstoken, Some(refreshid)).toOption.isDefined shouldBe true

        When("the account is suspended")
        val suspendresult = _execute_request(
          component,
          managerctx,
          Request.ofService(
            "Management",
            "updateUserStatus",
            properties = List(
              Property("userAccountId", userid.print, None),
              Property("status", "suspended", None),
              Property("suspensionReason", "policy_violation", None)
            )
          )
        )
        Then("the suspension update succeeds")
        suspendresult.toOption.isDefined shouldBe true

        When("the suspended account record is inspected")
        val cid = summon[ExecutionContext].entityStoreSpace.dataStoreCollection(userid).toOption.get
        val dsid = summon[ExecutionContext].entityStoreSpace.dataStoreEntryId(userid).toOption.get
        val datastore = summon[ExecutionContext].dataStoreSpace.dataStore(cid).toOption.get
        val suspended = _stored_record(userid)
        val suspendedsummary = suspended.map(_.fields.map(f => f.key -> Option(f.value).map(_.toString).orNull).toVector)
        Then("the suspended account reflects its suspension details")
        withClue(s"suspended=${suspendedsummary}") {
          suspended.flatMap(_.getAsC[UserAccountStatus]("status").toOption.flatten) shouldBe Some(UserAccountStatus.suspended)
          suspended.flatMap(_.getAny("suspendedAt")) should not be empty
          suspended.flatMap(_.getString("suspendedBy")) shouldBe Some(SecurityContext.Privilege.ApplicationContentManager.principalId.value)
          suspended.flatMap(_.getString("suspensionReason")) shouldBe Some("policy_violation")
        }

        When("suspended session tokens are authenticated")
        val suspendedaccess = ComponentFactory.authenticateAccessToken(accesstoken)(using managerctx)
        val suspendedrefresh = ComponentFactory.authenticateRefreshToken(refreshtoken)(using managerctx)
        Then("suspended session tokens are rejected")
        suspendedaccess.toOption shouldBe empty
        suspendedrefresh.toOption shouldBe empty

        When("the account is restored")
        val restoreddispatch = _execute_request(
          component,
          managerctx,
          Request.ofService(
            "Management",
            "updateUserStatus",
            properties = List(
              Property("userAccountId", userid.print, None),
              Property("status", "registered", None)
            )
          )
        )
        Then("the restoration update succeeds")
        restoreddispatch.toOption.isDefined shouldBe true

        When("the restored account record is inspected")
        val restored = _stored_record(userid)
        val restoredsummary = restored.map(r =>
          Vector(
            "status" -> r.getAny("status").flatMap(x => Option(x).map(_.toString)).orNull,
            "suspendedAt" -> r.getAny("suspendedAt").flatMap(x => Option(x).map(_.toString)).orNull,
            "suspendedBy" -> r.getAny("suspendedBy").flatMap(x => Option(x).map(_.toString)).orNull,
            "suspensionReason" -> r.getAny("suspensionReason").flatMap(x => Option(x).map(_.toString)).orNull
          )
        )
        Then("restoring the account clears suspension details")
        withClue(s"restored=${restoredsummary}") {
          restored.flatMap(_.getAsC[UserAccountStatus]("status").toOption.flatten) shouldBe Some(UserAccountStatus.registered)
          restored.flatMap(_.getAny("suspendedAt")).forall(java.util.Objects.isNull) shouldBe true
          restored.flatMap(_.getAny("suspendedBy")).forall(java.util.Objects.isNull) shouldBe true
          restored.flatMap(_.getAny("suspensionReason")).forall(java.util.Objects.isNull) shouldBe true
        }
      }
    }


    "password reset and two-factor authentication" which {
      "request password reset without leaking account existence and confirm it with the issued token" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        val anonymousctx = _with_security(
          fixture,
          "password_reset_owner",
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )

        When("the account is registered")
        val registered = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "register",
            properties = List(
              Property("name", "Reset User", None),
              Property("title", "member", None),
              Property("loginName", "reset-user", None),
              Property("email", "reset-user@example.com", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("registration succeeds")
        withClue(s"registered=$registered") {
          registered.toOption.isDefined shouldBe true
        }

        When("password reset requests are submitted")
        val acceptedknown = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "requestPasswordReset",
            properties = List(Property("email", "reset-user@example.com", None))
          )
        )
        val acceptedunknown = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "requestPasswordReset",
            properties = List(Property("email", "missing@example.com", None))
          )
        )
        val resetdelivery = MessageDeliveryStubComponent.deliveries.lastOption.getOrElse(fail("missing reset notification"))
        val resettoken = resetdelivery.attributes.getOrElse("resetToken", fail("missing reset token"))
        Then("both reset requests are accepted without leaking account existence")
        acceptedknown.toOption.isDefined shouldBe true
        acceptedunknown.toOption.isDefined shouldBe true
        resetdelivery.recipient shouldBe "reset-user@example.com"

        When("the issued reset token is confirmed")
        val confirm = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "confirmPasswordReset",
            properties = List(
              Property("token", resettoken, None),
              Property("newPassword", "secret-2", None)
            )
          )
        )
        Then("the password reset confirmation succeeds")
        confirm.toOption.isDefined shouldBe true

        When("the old password is attempted")
        val oldlogin = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "login",
            properties = List(
              Property("username", "reset-user", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("the old password is rejected")
        oldlogin.isSuccess shouldBe false

        When("the new password is used")
        val newlogin = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "login",
            properties = List(
              Property("username", "reset-user", None),
              Property("password", "secret-2", None)
            )
          )
        )
        Then("the new password succeeds")
        newlogin.toOption.isDefined shouldBe true
      }

      "enroll two factor and require challenge completion for subsequent login" in {
        Given("the scenario preconditions are established")
        val fixture = _fixture()
        val component = _component()
        val anonymousctx = _with_security(
          fixture,
          "two_factor_owner",
          withaccesstoken = false,
          extraattributes = Map("anonymous" -> "true")
        )

        When("the account is registered")
        val registered = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "register",
            properties = List(
              Property("name", "Two Factor User", None),
              Property("title", "member", None),
              Property("loginName", "twofactor", None),
              Property("email", "twofactor@example.com", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("registration succeeds")
        withClue(s"registered=$registered") {
          registered.toOption.isDefined shouldBe true
        }

        When("the account logs in before two-factor enrollment")
        val loginbeforeenroll = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "login",
            properties = List(
              Property("username", "twofactor", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("pre-enrollment login succeeds")
        loginbeforeenroll.toOption.isDefined shouldBe true

        When("the authenticated account context is prepared")
        val loginrecord = loginbeforeenroll.toOption.get.asInstanceOf[RecordResponse].record
        val (expecteduserid, expectedcredentialid) = _registered_authentication_ids(
          registered.toOption.get.asInstanceOf[RecordResponse].record
        )(using fixture.executioncontext)
        _check_authenticated_wire(loginrecord, expecteduserid, Some(expectedcredentialid))
        val userid = loginrecord.getAsC[EntityId]("userAccountId").toOption.flatten
          .map(_.print)
          .orElse(loginrecord.getString("userAccountId"))
          .getOrElse(fail("missing user account id"))
        val authenticatedctx = _with_security(fixture, "two_factor_owner", extraattributes = Map("userAccountId" -> userid))

        When("two-factor enrollment is requested")
        val enrolled = _execute_request(
          component,
          authenticatedctx,
          Request.ofService("User", "enrollTwoFactor", properties = List(Property("userAccountId", userid, None)))
        )
        Then("enrollment succeeds and sends notification")
        enrolled.toOption.isDefined shouldBe true
        MessageDeliveryStubComponent.deliveries.lastOption.map(_.subject) shouldBe Some(Some("Two-factor authentication enabled"))

        When("a subsequent login is challenged")
        MessageDeliveryStubComponent.clearDeliveries()
        val challenged = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "login",
            properties = List(
              Property("username", "twofactor", None),
              Property("password", "secret", None)
            )
          )
        )
        Then("the login challenge is issued")
        challenged.toOption.isDefined shouldBe true

        When("the issued challenge is inspected")
        val challengedrecord = challenged.toOption.get.asInstanceOf[RecordResponse].record
        val challengeid = challengedrecord.getString("challengeId").getOrElse(fail("missing challenge id"))
        val challengedelivery = MessageDeliveryStubComponent.deliveries.lastOption.getOrElse(fail("missing two-factor notification"))
        val code = challengedelivery.attributes.getOrElse("code", fail("missing verification code"))
        Then("the challenge requires the expected code")
        challengedrecord.getBoolean("twoFactorRequired") shouldBe Some(true)
        challengedelivery.recipient shouldBe "twofactor@example.com"

        When("the actual challenge response passes through the normal runtime JSON converter")
        val challengejson = _authentication_wire(challengedrecord)
        Then("the public challenge preserves identity and requires verification without session tokens")
        challengedrecord.fields.map(_.key).toSet shouldBe Set(
          "userAccountId", "credentialId", "twoFactorRequired", "challengeId", "channel", "authenticated"
        )
        challengejson.asObject.map(_.keys.toSet) shouldBe Some(Set(
          "user_account_id", "credential_id", "two_factor_required", "challenge_id", "channel", "authenticated"
        ))
        challengejson.hcursor.get[String]("user_account_id").toOption.contains(expecteduserid) shouldBe true
        challengejson.hcursor.get[String]("credential_id").toOption.contains(expectedcredentialid) shouldBe true
        challengejson.hcursor.get[Boolean]("authenticated").toOption shouldBe Some(false)
        challengejson.hcursor.get[Boolean]("two_factor_required").toOption shouldBe Some(true)
        challengejson.hcursor.get[String]("challenge_id").toOption shouldBe Some(challengeid)
        challengejson.hcursor.get[String]("channel").toOption shouldBe Some("email")
        challengejson.hcursor.downField("access_token").succeeded shouldBe false
        challengejson.hcursor.downField("refresh_token").succeeded shouldBe false

        When("an invalid challenge code is submitted")
        val invalid = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "verifyTwoFactorLogin",
            properties = List(
              Property("challengeId", challengeid, None),
              Property("code", "000000", None)
            )
          )
        )
        Then("the invalid challenge code is rejected")
        invalid.isSuccess shouldBe false

        When("the valid challenge code is submitted")
        val verified = _execute_request(
          component,
          anonymousctx,
          Request.ofService(
            "User",
            "verifyTwoFactorLogin",
            properties = List(
              Property("challengeId", challengeid, None),
              Property("code", code, None)
            )
          )
        )
        Then("the valid challenge code is accepted")
        verified.toOption.isDefined shouldBe true
        When("the verified access session is inspected")
        val verifiedrecord = verified.toOption.get.asInstanceOf[RecordResponse].record
        Then("the valid challenge code produces an access session")
        verifiedrecord.getString("accessSessionId") should not be empty
        _check_authenticated_wire(verifiedrecord, expecteduserid, Some(expectedcredentialid))
        verifiedrecord.getString("accessSessionId").exists(_ != challengeid) shouldBe true
      }

    }
  }
  private def _registered_authentication_ids(record: Record)(using ctx: ExecutionContext): (String, String) = {
    val userid = record.getAsC[EntityId]("id").toOption.flatten.getOrElse(fail("registered account identity missing"))
    val credentialid = _stored_records(org.simplemodeling.textus.useraccount.entity.Credential.collectionId)
      .find(_.getString("userAccountId").contains(userid.print))
      .flatMap(_.getAsC[EntityId]("id").toOption.flatten)
      .getOrElse(fail("registered credential identity missing"))
    (userid.print, credentialid.print)
  }

  private def _authentication_wire(record: Record): io.circe.Json = {
    val transformed = RuntimeContext.Context.default.transformRecord(record)
    val encoded = org.goldenport.record.io.RecordEncoder.jsonC(transformed).toOption
      .getOrElse(fail("authentication response must encode through the normal JSON converter"))
    io.circe.parser.parse(encoded).toOption
      .getOrElse(fail("authentication response must parse as JSON"))
  }

  private def _check_authenticated_wire(record: Record, userid: String, credentialid: Option[String]): Unit = {
    When("the actual authenticated response passes through the normal runtime JSON converter")
    val json = _authentication_wire(record)
    val identitykeys = credentialid.map(_ => Set("credentialId")).getOrElse(Set.empty[String])
    val wireidentitykeys = credentialid.map(_ => Set("credential_id")).getOrElse(Set.empty[String])
    Then("canonical identities, authentication and the complete session pair survive public JSON conversion")
    record.fields.map(_.key).toSet shouldBe (Set(
      "userAccountId", "accessSessionId", "accessToken", "refreshSessionId", "refreshToken", "authenticated"
    ) ++ identitykeys)
    json.asObject.map(_.keys.toSet) shouldBe Some(Set(
      "user_account_id", "access_session_id", "access_token", "refresh_session_id", "refresh_token", "authenticated"
    ) ++ wireidentitykeys)
    json.hcursor.get[String]("user_account_id").toOption.contains(userid) shouldBe true
    credentialid.foreach { expected =>
      json.hcursor.get[String]("credential_id").toOption.contains(expected) shouldBe true
    }
    json.hcursor.get[Boolean]("authenticated").toOption shouldBe Some(true)
    Vector(
      "accessSessionId" -> "access_session_id", "accessToken" -> "access_token",
      "refreshSessionId" -> "refresh_session_id", "refreshToken" -> "refresh_token"
    ).foreach { case (internal, external) =>
      val original = record.getString(internal)
      original.exists(_.nonEmpty) shouldBe true
      json.hcursor.get[String](external).toOption.contains(original.get) shouldBe true
    }
  }

  private final class ScanRejectingAccessSessionDataStore(delegate: SearchableDataStore) extends SearchableDataStore
      with org.goldenport.cncf.datastore.EntityCreateDataStore {
    private var _access_session_empty_searches = 0

    override def entityMutationProviderCapabilities: org.goldenport.cncf.datastore.EntityMutationProviderCapabilities =
      delegate match {
        case provider: org.goldenport.cncf.datastore.EntityCreateDataStore => provider.entityMutationProviderCapabilities
        case _ => org.goldenport.cncf.datastore.EntityMutationProviderCapabilities.empty
      }

    override def createEntity(plan: org.goldenport.cncf.datastore.EntityCreatePlan)(using ctx: ExecutionContext): org.goldenport.Consequence[org.goldenport.cncf.datastore.EntityCreateResult] =
      delegate match {
        case provider: org.goldenport.cncf.datastore.EntityCreateDataStore => provider.createEntity(plan)
        case _ => super.createEntity(plan)
      }

    def accessSessionEmptySearches: Int = _access_session_empty_searches

    def isAccept(collection: DataStore.CollectionId): Boolean =
      delegate.isAccept(collection)

    def create(collection: DataStore.CollectionId, id: DataStore.EntryId, record: Record)(using ctx: ExecutionContext): org.goldenport.Consequence[Unit] =
      delegate.create(collection, id, record)

    def load(collection: DataStore.CollectionId, id: DataStore.EntryId)(using ctx: ExecutionContext): org.goldenport.Consequence[Option[Record]] =
      delegate.load(collection, id)

    def save(collection: DataStore.CollectionId, id: DataStore.EntryId, record: Record)(using ctx: ExecutionContext): org.goldenport.Consequence[Unit] =
      delegate.save(collection, id, record)

    def update(collection: DataStore.CollectionId, id: DataStore.EntryId, changes: Record)(using ctx: ExecutionContext): org.goldenport.Consequence[Unit] =
      delegate.update(collection, id, changes)

    def delete(collection: DataStore.CollectionId, id: DataStore.EntryId)(using ctx: ExecutionContext): org.goldenport.Consequence[Unit] =
      delegate.delete(collection, id)

    def search(collection: DataStore.CollectionId, directive: org.goldenport.cncf.datastore.QueryDirective): org.goldenport.Consequence[org.goldenport.cncf.datastore.SearchResult] =
      if (collection == DataStore.CollectionId.EntityStore(AccessSessionQuery.collectionId) && directive.query == org.goldenport.cncf.datastore.Query.Empty) {
        _access_session_empty_searches += 1
        org.goldenport.Consequence.operationInvalid("access-session-empty-scan", "canonical session lookup must use the EntityStore direct path")
      } else
        delegate.search(collection, directive)

    def prepare(tx: org.goldenport.cncf.unitofwork.TransactionContext): org.goldenport.cncf.unitofwork.PrepareResult =
      delegate.prepare(tx)

    def commit(tx: org.goldenport.cncf.unitofwork.TransactionContext): Unit =
      delegate.commit(tx)

    def abort(tx: org.goldenport.cncf.unitofwork.TransactionContext): Unit =
      delegate.abort(tx)
  }

  private def _fixture(): Fixture = {
    _fixture(DataStore.inMemorySearchable())
  }

  private def _with_separate_application_store(body: (Fixture, Component, SqlDataStore) => Unit): Unit = {
    val work = java.nio.file.Path.of("target", "user-account-operation-store-spec")
    java.nio.file.Files.createDirectories(work)
    val path = java.nio.file.Files.createTempFile(work, "application-", ".sqlite")
    val persisted = SqlDataStore.sqlite(path.toAbsolutePath.toString, config = SqlDataStore.Config(normalizeColumnNames = true))
    val fixture = _fixture(DataStore.inMemorySearchable())
    val component = _component(Configuration(Map(
      "textus.datastore.kind" -> ConfigurationValue.StringValue("sqlite"),
      "textus.datastore.path" -> ConfigurationValue.StringValue(path.toAbsolutePath.toString),
      "textus.datastore.sqlite.normalize-column-names" -> ConfigurationValue.StringValue("true"))))
    val space = fixture.executioncontext.dataStoreSpace
    val fallback = space.dataStore(DataStore.CollectionId.EntityStore(UserAccountQuery.collectionId)).TAKE
    space.bindDataStore(fallback)
    val original = space.captureBinding()
    try body(fixture, component, persisted)
    finally {
      space.restoreBinding(original)
      component.subsystem.foreach(_.shutdown())
      persisted.closeC().TAKE
      space.clearBoundDataStore()
      java.nio.file.Files.deleteIfExists(path)
    }
  }

  private def _sqlite_fixture(): Fixture = {
    _fixture(SqlDataStore.sqlite(":memory:", config = SqlDataStore.Config(normalizeColumnNames = true)))
  }

  private def _fixture(datastore: DataStore): Fixture = {
    ComponentFactory.resetLoginWorkingSetForTest()
    ComponentFactory.resetEphemeralSecurityStateForTest()
    MessageDeliveryStubComponent.clearDeliveries()
    val datastorespace = new DataStoreSpace().addDataStore(datastore)
    val entitystorespace = org.goldenport.cncf.entity.EntityStoreSpace.create(
      ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
    )
    val base = ExecutionContext.create()
    val core = RuntimeContext.core(
      name = "textus-user-account-datastore-probe",
      parent = None,
      observabilityContext = base.observability,
      datastore = Some(DataStoreContext(datastorespace)),
      entitystore = Some(EntityStoreContext(entitystorespace)),
      entityspace = Some(EntitySpaceContext(_bootstrapped_component(Configuration.empty).entitySpace))
    )
    val eventengine = org.goldenport.cncf.event.EventEngine.noop(DataStore.noop())
    def _build_(security: SecurityContext): ExecutionContext = {
      lazy val context: ExecutionContext = ExecutionContext.withSecurityContext(
        ExecutionContext.withRuntimeContext(base, runtime),
        security
      )
      lazy val uow = new org.goldenport.cncf.unitofwork.UnitOfWork(context, eventengine, org.goldenport.cncf.unitofwork.CommitRecorder.noop)
      lazy val interpreter = new org.goldenport.cncf.unitofwork.UnitOfWorkInterpreter(uow)
      lazy val idinterpreter = new (org.goldenport.cncf.unitofwork.UnitOfWorkOp ~> org.goldenport.Consequence) {
        def apply[A](fa: org.goldenport.cncf.unitofwork.UnitOfWorkOp[A]) = org.goldenport.Consequence(interpreter.execute(fa))
      }
      lazy val runtime = new RuntimeContext(
        core = core,
        unitOfWorkSupplier = () => uow,
        unitOfWorkInterpreterFn = idinterpreter,
        commitAction = uowarg => { val _ = uowarg.commit(); () },
        abortAction = uowarg => { val _ = uowarg.rollback(); () },
        disposeAction = _ => (),
        token = "textus-user-account-datastore-probe"
      )
      context
    }
    Fixture(_build_(_security_context("probe_principal")), _build_)
  }

  private def _execute_request(
    component: Component,
    ctx: ExecutionContext,
    request: Request
  ): org.goldenport.Consequence[OperationResponse] =
    component.logic.makeOperationRequest(request).flatMap {
      case action: Action =>
        val call = component.logic.createActionCall(action, ctx)
        component.actionEngine.execute(call)
      case other =>
        org.goldenport.Consequence.operationInvalid("request", s"request did not resolve to action: $other")
    }

  private def _with_security(
    fixture: Fixture,
    principalid: String,
    withaccesstoken: Boolean = true,
    extraattributes: Map[String, String] = Map.empty,
    privilege: SecurityContext.Privilege = SecurityContext.Privilege.User
  ): ExecutionContext =
    fixture.contextfor(_security_context(principalid, withaccesstoken, extraattributes, privilege))

  private def _security_context(
    principalid: String,
    withaccesstoken: Boolean = true,
    extraattributes: Map[String, String] = Map.empty,
    privilege: SecurityContext.Privilege = SecurityContext.Privilege.User,
    session: Option[SessionContext] = None
  ): SecurityContext = {
    SecurityContext(
      principal = new Principal {
        def id: PrincipalId = PrincipalId(principalid)
        def attributes: Map[String, String] =
          privilege.attributes ++
            (if (withaccesstoken) Map("accessToken" -> s"token-$principalid") else Map.empty) ++
            extraattributes
      },
      capabilities = privilege.capabilities,
      level = privilege.level,
      session = session
    )
  }

  private def _seed_user_account(
    id: EntityId,
    ownerprincipalid: String,
    email: String,
    loginname: Option[String] = None,
    status: UserAccountStatus = UserAccountStatus.registered,
    emailverifiedat: Option[java.time.Instant] = None,
    phonenumber: Option[String] = None,
    phoneverifiedat: Option[java.time.Instant] = None,
    locale: Option[String] = None,
    timezone: Option[String] = None
  )(using ExecutionContext) = {
    val principal = ObjectId(Identifier(ownerprincipalid))
    val rights = SecurityAttributes.Rights(
      SecurityAttributes.Rights.Permissions(read = true, write = true, execute = true),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false)
    )
    val entity = UserAccountCreateEntity(
      id = Some(id),
      nameAttributes = NameAttributes.simple(Name("owner")),
      descriptiveAttributes = DescriptiveAttributes.empty,
      contentAttributes = ContentAttributes.empty,
      lifecycleAttributes = _lifecycle_attributes,
      publicationAttributes = PublicationAttributes(None, None, None, None, None),
      securityAttributes = SecurityAttributes(principal, principal, rights, principal),
      resourceAttributes = ResourceAttributes(),
      auditAttributes = AuditAttributes(),
      mediaAttributes = MediaAttributes(None, Vector.empty, Vector.empty, Vector.empty, Vector.empty),
      contextualAttribute = ContextualAttributes(),
      email = EmailAddress.parse(email).TAKE,
      loginName = loginname.map(UserAccountLoginName(_)),
      emailVerifiedAt = emailverifiedat,
      phoneNumber = phonenumber.map(PhoneNumber.parse(_).TAKE),
      locale = locale.map(java.util.Locale.forLanguageTag),
      timeZone = timezone.map(java.util.TimeZone.getTimeZone),
      phoneVerifiedAt = phoneverifiedat,
      lastLoginAt = None,
      passwordChangedAt = None,
      suspendedAt = None,
      suspendedBy = None,
      suspensionReason = None,
      status = status
    )
    EntityStore.standard().create(entity).map(_ => ())
  }

  private def _native_records[A](
    collectionid: org.simplemodeling.model.datatype.EntityCollectionId
  )(using persistent: EntityPersistent[A], ctx: ExecutionContext): Vector[Record] =
    EntityStore.standard()
      .searchInternal[A](EntityQuery(collectionid, org.goldenport.cncf.directive.Query(Record.empty)))
      .TAKE.data.map(persistent.toRecord)

  private def _native_record[A](id: EntityId)(using persistent: EntityPersistent[A], ctx: ExecutionContext): Option[Record] =
    EntityStore.standard().load[A](id).TAKE.map(persistent.toRecord)

  private def _stored_records(
    collectionid: org.simplemodeling.model.datatype.EntityCollectionId
  )(using ExecutionContext): Vector[Record] =
    if (collectionid == org.simplemodeling.textus.useraccount.entity.UserAccount.collectionId)
      _native_records[org.simplemodeling.textus.useraccount.entity.UserAccount](collectionid)
    else if (collectionid == org.simplemodeling.textus.useraccount.entity.Credential.collectionId)
      _native_records[org.simplemodeling.textus.useraccount.entity.Credential](collectionid)
    else if (collectionid == org.simplemodeling.textus.useraccount.entity.AccessSession.collectionId)
      _native_records[org.simplemodeling.textus.useraccount.entity.AccessSession](collectionid)
    else if (collectionid == org.simplemodeling.textus.useraccount.entity.RefreshSession.collectionId)
      _native_records[org.simplemodeling.textus.useraccount.entity.RefreshSession](collectionid)
    else if (collectionid == org.simplemodeling.textus.useraccount.entity.FederatedIdentity.collectionId)
      _native_records[org.simplemodeling.textus.useraccount.entity.FederatedIdentity](collectionid)
    else if (collectionid == org.simplemodeling.textus.useraccount.entity.UserProfile.collectionId)
      _native_records[org.simplemodeling.textus.useraccount.entity.UserProfile](collectionid)
    else
      fail(s"No native observation codec for collection: $collectionid")

  private def _stored_record(id: EntityId)(using ExecutionContext): Option[Record] =
    if (id.collection == org.simplemodeling.textus.useraccount.entity.UserAccount.collectionId)
      _native_record[org.simplemodeling.textus.useraccount.entity.UserAccount](id)
    else if (id.collection == org.simplemodeling.textus.useraccount.entity.Credential.collectionId)
      _native_record[org.simplemodeling.textus.useraccount.entity.Credential](id)
    else if (id.collection == org.simplemodeling.textus.useraccount.entity.AccessSession.collectionId)
      _native_record[org.simplemodeling.textus.useraccount.entity.AccessSession](id)
    else if (id.collection == org.simplemodeling.textus.useraccount.entity.RefreshSession.collectionId)
      _native_record[org.simplemodeling.textus.useraccount.entity.RefreshSession](id)
    else if (id.collection == org.simplemodeling.textus.useraccount.entity.FederatedIdentity.collectionId)
      _native_record[org.simplemodeling.textus.useraccount.entity.FederatedIdentity](id)
    else if (id.collection == org.simplemodeling.textus.useraccount.entity.UserProfile.collectionId)
      _native_record[org.simplemodeling.textus.useraccount.entity.UserProfile](id)
    else
      fail(s"No native observation codec for collection: ${id.collection}")

  private def _native_changes[A](id: EntityId, patch: A)(using persistent: EntityPersistentUpdate[A], ctx: ExecutionContext): Record = {
    val cid = ctx.entityStoreSpace.dataStoreCollection(id).TAKE
    val datastore = ctx.dataStoreSpace.dataStore(cid).TAKE
    val changes = persistent.toStoreChangesRecordC(id.collection, patch).TAKE
    Record(changes.fields.map(field => field.copy(key = datastore.recordKey(field.key))))
  }

  private def _seed_credential(
    userid: EntityId,
    ownerprincipalid: String,
    password: String
  )(using ExecutionContext) = {
    val credentialid = _credential_id("credential")
    val principal = ObjectId(Identifier(ownerprincipalid))
    val rights = SecurityAttributes.Rights(
      SecurityAttributes.Rights.Permissions(read = true, write = true, execute = true),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false)
    )
    val entity = CredentialCreateEntity(
      id = Some(credentialid),
      nameAttributes = NameAttributes.simple(Name("credential")),
      descriptiveAttributes = DescriptiveAttributes.empty,
      contentAttributes = ContentAttributes.empty,
      lifecycleAttributes = _lifecycle_attributes,
      publicationAttributes = PublicationAttributes(None, None, None, None, None),
      securityAttributes = SecurityAttributes(principal, principal, rights, principal),
      resourceAttributes = ResourceAttributes(),
      auditAttributes = AuditAttributes(),
      mediaAttributes = MediaAttributes(None, Vector.empty, Vector.empty, Vector.empty, Vector.empty),
      contextualAttribute = ContextualAttributes(),
      userAccountId = userid,
      passwordHash = UserAccountPasswordHash(_password_hash(password))
    )
    EntityStore.standard().create(entity).map(_ => ())
  }

  private def _seed_access_session(
    userid: EntityId,
    ownerprincipalid: String,
    token: String,
    refreshsessionid: Option[EntityId] = None
  )(using ExecutionContext) = {
    val sessionid = _access_session_id("access_session")
    val principal = ObjectId(Identifier(ownerprincipalid))
    val rights = SecurityAttributes.Rights(
      SecurityAttributes.Rights.Permissions(read = true, write = true, execute = true),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false)
    )
    val entity = AccessSessionCreateEntity(
      id = Some(sessionid),
      nameAttributes = NameAttributes.simple(Name("access_session")),
      descriptiveAttributes = DescriptiveAttributes.empty,
      contentAttributes = ContentAttributes.empty,
      lifecycleAttributes = _lifecycle_attributes,
      publicationAttributes = PublicationAttributes(None, None, None, None, None),
      securityAttributes = SecurityAttributes(principal, principal, rights, principal),
      resourceAttributesInput = ResourceAttributes(),
      auditAttributes = AuditAttributes(),
      mediaAttributes = MediaAttributes(None, Vector.empty, Vector.empty, Vector.empty, Vector.empty),
      contextualAttribute = ContextualAttributes(),
      userAccountId = userid,
      refreshSessionId = refreshsessionid.map(x => UserAccountSessionReference(x.print)),
      tokenHash = UserAccountTokenHash(_password_hash(token)),
      issuedAt = java.time.Instant.parse("2026-04-09T00:00:00Z"),
      expiresAt = java.time.Instant.parse("2099-01-01T00:00:00Z"),
      revokedAt = None,
      lastAccessedAt = None,
      clientId = None,
      deviceInfo = None,
      ipAddress = None,
      userAgent = None
    )
    EntityStore.standard().create(entity).map(_ => sessionid)
  }

  private def _seed_user_profile(
    userid: EntityId,
    ownerprincipalid: String,
    profileid: Option[EntityId] = None
  )(using ExecutionContext) = {
    val id = profileid.getOrElse(_user_profile_id("user_profile"))
    val principal = ObjectId(Identifier(ownerprincipalid))
    val rights = SecurityAttributes.Rights(
      SecurityAttributes.Rights.Permissions(read = true, write = true, execute = true),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false)
    )
    val entity = UserProfileCreateEntity(
      id = Some(id),
      nameAttributes = NameAttributes.simple(Name("user_profile")),
      descriptiveAttributes = DescriptiveAttributes.empty,
      contentAttributes = ContentAttributes.empty,
      lifecycleAttributes = _lifecycle_attributes,
      publicationAttributes = PublicationAttributes(None, None, None, None, None),
      securityAttributes = SecurityAttributes(principal, principal, rights, principal),
      resourceAttributes = ResourceAttributes(),
      auditAttributes = AuditAttributes(),
      mediaAttributes = MediaAttributes(None, Vector.empty, Vector.empty, Vector.empty, Vector.empty),
      contextualAttribute = ContextualAttributes(),
      userAccountId = userid,
      identityPresentation = Some(
        IdentityPresentation.create(
          Name("Integration"),
          Name("User"),
          Name("インテグレーション"),
          Name("ユーザー"),
          Name("Integration User"),
          Name("integ-user"),
          URI.create("https://example.com/avatar/integration-user.png").toURL
        )
      ),
      personalProfile = None,
      organizationSupport = Some(
        OrganizationSupport.create(
          Name("Textus"),
          Name("Engineering"),
          Name("Principal User")
        )
      )
    )
    EntityStore.standard().create(entity).map(_ => id)
  }

  private def _seed_refresh_session(
    userid: EntityId,
    ownerprincipalid: String,
    token: String
  )(using ExecutionContext) = {
    val sessionid = _refresh_session_id("refresh_session")
    val principal = ObjectId(Identifier(ownerprincipalid))
    val rights = SecurityAttributes.Rights(
      SecurityAttributes.Rights.Permissions(read = true, write = true, execute = true),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false)
    )
    val entity = org.simplemodeling.textus.useraccount.entity.create.RefreshSession(
      id = Some(sessionid),
      nameAttributes = NameAttributes.simple(Name("refresh_session")),
      descriptiveAttributes = DescriptiveAttributes.empty,
      contentAttributes = ContentAttributes.empty,
      lifecycleAttributes = _lifecycle_attributes,
      publicationAttributes = PublicationAttributes(None, None, None, None, None),
      securityAttributes = SecurityAttributes(principal, principal, rights, principal),
      resourceAttributesInput = ResourceAttributes(),
      auditAttributes = AuditAttributes(),
      mediaAttributes = MediaAttributes(None, Vector.empty, Vector.empty, Vector.empty, Vector.empty),
      contextualAttribute = ContextualAttributes(),
      userAccountId = userid,
      successorSessionId = None,
      tokenHash = UserAccountTokenHash(_password_hash(token)),
      issuedAt = java.time.Instant.parse("2026-04-09T00:00:00Z"),
      expiresAt = java.time.Instant.parse("2099-01-01T00:00:00Z"),
      revokedAt = None,
      rotatedAt = None,
      clientId = None,
      deviceInfo = None,
      ipAddress = None,
      userAgent = None
    )
    EntityStore.standard().create(entity).map(_ => sessionid)
  }

  private def _user_account_id(label: String): EntityId =
    _entity_id(UserAccountQuery.collectionId, label)

  private def _credential_id(label: String): EntityId =
    _entity_id(org.simplemodeling.textus.useraccount.entity.query.Credential.collectionId, label)

  private def _access_session_id(label: String)(using ctx: ExecutionContext): EntityId =
    ComponentFactory.generateSessionEntityId(AccessSessionQuery.collectionId)

  private def _refresh_session_id(label: String)(using ctx: ExecutionContext): EntityId =
    ComponentFactory.generateSessionEntityId(RefreshSessionQuery.collectionId)

  private def _user_profile_id(label: String): EntityId =
    _entity_id(UserProfileQuery.collectionId, label)

  private def _entity_id(
    collectionid: org.simplemodeling.model.datatype.EntityCollectionId,
    label: String
  ): EntityId =
    EntityId.bridgeFromParts(
      collectionid.major,
      collectionid.minor,
      collectionid,
      timestamp = java.time.Instant.EPOCH,
      entropy = _id_entropy(label)
    ).TAKE

  private def _id_entropy(label: String): String = {
    val normalized = label.replaceAll("[^A-Za-z0-9_]", "_")
    val head = if normalized.headOption.exists(_.isLetter) then normalized else s"x_$normalized"
    s"${head}_${System.nanoTime}"
  }

  private def _password_hash(password: String): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.digest(password.getBytes("UTF-8")).iterator.map(b => f"${b & 0xff}%02x").mkString
  }

  private final case class Fixture(
    executioncontext: ExecutionContext,
    contextfor: SecurityContext => ExecutionContext
  )

  private def _component(): Component = {
    _component(Configuration.empty)
  }

  private def _component(configuration: Configuration): Component = {
    _component(new ComponentFactory(), configuration)
  }

  private def _component(factory: ComponentFactory, configuration: Configuration): Component = {
    val subsystem = org.goldenport.cncf.subsystem.Subsystem(
      name = "textus-user-account-datastore-probe",
      configuration = ResolvedConfiguration(configuration, ConfigurationTrace.empty),
      aliasResolver = org.goldenport.cncf.path.AliasResolver.empty,
      runMode = org.goldenport.cncf.cli.RunMode.Command
    )
    val params = ComponentCreate(
      subsystem = subsystem,
      origin = ComponentOrigin.Builtin
    )
    val component = factory.createPrimary(params)
    val notificationstub = MessageDeliveryStubComponent.Factory.create(ComponentCreate(subsystem = subsystem, origin = ComponentOrigin.Builtin)).participants.head
    subsystem.add(Vector(notificationstub, component))
    subsystem.components.find(_.name == component.name).getOrElse(component)
  }

  private def _bootstrapped_component(configuration: Configuration): Component =
    new org.goldenport.cncf.component.ComponentFactory().bootstrap(_component(configuration))

  private def _debug_auth_configuration(
    seed: Boolean,
    autologin: Boolean,
    operationmode: String = "develop",
    loginname: String = "test",
    email: String = "test@example.com",
    password: String = "test"
  ): Configuration =
    Configuration(Map(
      "textus.operation-mode" -> ConfigurationValue.StringValue(operationmode),
      "textus.debug.auth.enabled" -> ConfigurationValue.StringValue("true"),
      "textus.debug.auth.seed-account.enabled" -> ConfigurationValue.StringValue(seed.toString),
      "textus.debug.auth.auto-login.enabled" -> ConfigurationValue.StringValue(autologin.toString),
      "textus.debug.auth.account.login-name" -> ConfigurationValue.StringValue(loginname),
      "textus.debug.auth.account.email" -> ConfigurationValue.StringValue(email),
      "textus.debug.auth.account.password" -> ConfigurationValue.StringValue(password),
      "textus.debug.auth.account.status" -> ConfigurationValue.StringValue("registered")
    ))

  private def _auth_profile_configuration(
    localpasswordenabled: Boolean,
    federationenabled: Boolean,
    providers: String
  ): Configuration =
    Configuration(Map(
      "textus.user-account.auth.local-password.enabled" -> ConfigurationValue.StringValue(localpasswordenabled.toString),
      "textus.user-account.auth.federation.enabled" -> ConfigurationValue.StringValue(federationenabled.toString),
      "textus.user-account.auth.federation.providers" -> ConfigurationValue.StringValue(providers)
    ))

  private def _debug_auth_nested_configuration(
    seed: Boolean,
    autologin: Boolean,
    loginname: String,
    email: String,
    password: String
  ): Configuration =
    Configuration(Map(
      "textus" -> ConfigurationValue.ObjectValue(Map(
        "operation-mode" -> ConfigurationValue.StringValue("develop"),
        "debug" -> ConfigurationValue.ObjectValue(Map(
          "auth" -> ConfigurationValue.ObjectValue(Map(
            "enabled" -> ConfigurationValue.BooleanValue(true),
            "seed-account" -> ConfigurationValue.ObjectValue(Map(
              "enabled" -> ConfigurationValue.BooleanValue(seed)
            )),
            "auto-login" -> ConfigurationValue.ObjectValue(Map(
              "enabled" -> ConfigurationValue.BooleanValue(autologin)
            )),
            "account" -> ConfigurationValue.ObjectValue(Map(
              "login-name" -> ConfigurationValue.StringValue(loginname),
              "email" -> ConfigurationValue.StringValue(email),
              "password" -> ConfigurationValue.StringValue(password),
              "status" -> ConfigurationValue.StringValue("active")
            ))
          ))
        ))
      ))
    ))

  private final case class ProbeUpdateAction(userid: EntityId) extends Action {
    override def name: String = "probeDirectUpdate"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeDirectUpdate",
        properties = List(Property("userAccountId", userid.print, None))
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeUpdateActionCall(core, this)
  }

  private final case class ProbeEntityPatchAction(userid: EntityId) extends Action {
    override def name: String = "probeEntityPatch"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeEntityPatch",
        properties = List(Property("userAccountId", userid.print, None))
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeEntityPatchActionCall(core, this)
  }

  private final case class ProbeWorkingSetUpsertAction(userid: EntityId) extends Action {
    override def name: String = "probeWorkingSetUpsert"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeWorkingSetUpsert",
        properties = List(Property("userAccountId", userid.print, None))
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeWorkingSetUpsertActionCall(core, this)
  }

  private final case class ProbeLoginWorkingSetOnlyAction(
    userid: EntityId
  ) extends Action {
    override def name: String = "probeLoginWorkingSetOnly"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeLoginWorkingSetOnly",
        properties = List(Property("userAccountId", userid.print, None))
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeLoginWorkingSetOnlyActionCall(core, this)
  }

  private final case class ProbeLoginSideEffectsAction(
    userid: EntityId
  ) extends Action {
    override def name: String = "probeLoginSideEffects"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeLoginSideEffects",
        properties = List(Property("userAccountId", userid.print, None))
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeLoginSideEffectsActionCall(core, this)
  }

  private final case class ProbeCompareRecoveredUserIdAction(
    expecteduserid: EntityId,
    email: String
  ) extends Action {
    override def name: String = "probeCompareRecoveredUserId"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeCompareRecoveredUserId",
        properties = List(
          Property("userAccountId", expecteduserid.print, None),
          Property("email", email, None)
        )
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeCompareRecoveredUserIdActionCall(core, this)
  }

  private final case class ProbeDumpRawUserRecordsAction(
    email: String
  ) extends Action {
    override def name: String = "probeDumpRawUserRecords"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeDumpRawUserRecords",
        properties = List(Property("email", email, None))
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeDumpRawUserRecordsActionCall(core, this)
  }

  private final case class ProbeTypedUserLoadAction(
    userid: EntityId
  ) extends Action {
    override def name: String = "probeTypedUserLoad"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeTypedUserLoad",
        properties = List(Property("userAccountId", userid.print, None))
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeTypedUserLoadActionCall(core, this)
  }

  private final case class ProbeRawUserLookupProcedureAction(
    email: String
  ) extends Action {
    override def name: String = "probeRawUserLookupProcedure"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeRawUserLookupProcedure",
        properties = List(Property("email", email, None))
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeRawUserLookupProcedureActionCall(core, this)
  }

  private final case class ProbeRawUserLookupLoginAction(
    email: String
  ) extends Action {
    override def name: String = "probeRawUserLookupLogin"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeRawUserLookupLogin",
        properties = List(
          Property("email", email, None)
        )
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeRawUserLookupLoginActionCall(core, this)
  }

  private final case class ProbeRawLookupLoginAction(
    email: String,
    password: String
  ) extends Action {
    override def name: String = "probeRawLookupLogin"
    override def request: Request =
      Request.ofService(
        "Probe",
        "probeRawLookupLogin",
        properties = List(
          Property("email", email, None),
          Property("password", password, None)
        )
      )
    override def createCall(core: ActionCall.Core): ActionCall =
      ProbeRawLookupLoginActionCall(core, this)
  }

  private final case class ProbeUpdateActionCall(
    core: ActionCall.Core,
    override val action: ProbeUpdateAction
  ) extends ProcedureActionCall {
    override def execute(): org.goldenport.Consequence[OperationResponse] = {
      given ExecutionContext = executionContext
      val cid = executionContext.entityStoreSpace.dataStoreCollection(action.userid).TAKE
      val eid = executionContext.entityStoreSpace.dataStoreEntryId(action.userid).TAKE
      val datastore = executionContext.dataStoreSpace.dataStore(cid).TAKE
      datastore.update(
        cid,
        eid,
        Record.dataAuto("emailVerifiedAt" -> "2026-04-07T00:00:00Z")
      ).TAKE
      org.goldenport.Consequence.success(OperationResponse.void)
    }
  }

  private final case class ProbeEntityPatchActionCall(
    core: ActionCall.Core,
    override val action: ProbeEntityPatchAction
  ) extends FunctionalActionCall
      with ActionCall.Core.Holder
      with org.goldenport.cncf.action.ActionCallFeaturePart {
    protected def build_Program =
      for
        patch <- exec_from(UserAccountUpdateEntity.createC(Record.dataAuto("emailVerifiedAt" -> "2026-04-07T00:00:00Z")))
        _ <- entity_update(action.userid, patch)
      yield
        OperationResponse.void
  }

  private final case class ProbeWorkingSetUpsertActionCall(
    core: ActionCall.Core,
    override val action: ProbeWorkingSetUpsertAction
  ) extends ProcedureActionCall {
    override def execute(): org.goldenport.Consequence[OperationResponse] = {
      given ExecutionContext = executionContext
      val user =
        EntityStore
          .standard()
          .load[org.simplemodeling.textus.useraccount.entity.UserAccount](action.userid)
          .flatMap(x => org.goldenport.Consequence.successOrEntityNotFound(x)(action.userid))
          .TAKE
      component
        .flatMap(_.entitySpace.entityOption[Any](UserAccountQuery.collectionId.name))
        .flatMap(_.storage.memoryRealm)
        .foreach(_.put(user))
      org.goldenport.Consequence.success(OperationResponse.void)
    }
  }

  private final case class ProbeLoginWorkingSetOnlyActionCall(
    core: ActionCall.Core,
    override val action: ProbeLoginWorkingSetOnlyAction
  ) extends ProcedureActionCall {
    override def execute(): org.goldenport.Consequence[OperationResponse] = {
      given ExecutionContext = executionContext
      val user =
        EntityStore
          .standard()
          .load[org.simplemodeling.textus.useraccount.entity.UserAccount](action.userid)
          .flatMap(x => org.goldenport.Consequence.successOrEntityNotFound(x)(action.userid))
          .TAKE
      component
        .flatMap(_.entitySpace.entityOption[Any](UserAccountQuery.collectionId.name))
        .flatMap(_.storage.memoryRealm)
        .foreach(_.put(user))
      org.goldenport.Consequence.success(
        OperationResponse(
          Record.data(
            "userAccountId" -> user.id.print,
            "authenticated" -> true
          )
        )
      )
    }
  }

  private final case class ProbeLoginSideEffectsActionCall(
    core: ActionCall.Core,
    override val action: ProbeLoginSideEffectsAction
  ) extends FunctionalActionCall
      with ActionCall.Core.Holder
      with org.goldenport.cncf.action.ActionCallFeaturePart {
    protected def build_Program =
      for
        patch <- exec_from(UserAccountUpdateEntity.createC(Record.dataAuto("lastLoginAt" -> "2026-04-07T00:00:00Z")))
        _ <- entity_update(action.userid, patch)
        user <- exec_from(
          {
            given ExecutionContext = executionContext
            EntityStore
              .standard()
              .load[org.simplemodeling.textus.useraccount.entity.UserAccount](action.userid)
          }
            .flatMap(x => org.goldenport.Consequence.successOrEntityNotFound(x)(action.userid))
        )
        _ <- exec_from {
          component
            .flatMap(_.entitySpace.entityOption[Any](UserAccountQuery.collectionId.name))
            .flatMap(_.storage.memoryRealm)
            .foreach(_.put(user))
          org.goldenport.Consequence.unit
        }
      yield
        OperationResponse(
          Record.data(
            "userAccountId" -> user.id.print,
            "authenticated" -> true
          )
        )
  }

  private final case class ProbeCompareRecoveredUserIdActionCall(
    core: ActionCall.Core,
    override val action: ProbeCompareRecoveredUserIdAction
  ) extends ProcedureActionCall {
    override def execute(): org.goldenport.Consequence[OperationResponse] = {
      given ExecutionContext = executionContext
      val records = _stored_records(UserAccountQuery.collectionId)
      val record = records.find(_.getString("email").contains(action.email)).get
      val recovered = record.getAsC[EntityId]("id").flatMap(x => org.goldenport.Consequence.successOrPropertyNotFound("id", x)).TAKE
      println(s"EXPECTED-ID=${action.expecteduserid.print}")
      println(s"RECOVERED-ID=${recovered.print}")
      println(s"EXPECTED-COLLECTION=${action.expecteduserid.collection}")
      println(s"RECOVERED-COLLECTION=${recovered.collection}")
      org.goldenport.Consequence.success(
        OperationResponse.create(
          Record.data(
            "expected" -> action.expecteduserid.print,
            "recovered" -> recovered.print
          )
        )
      )
    }
  }

  private final case class ProbeDumpRawUserRecordsActionCall(
    core: ActionCall.Core,
    override val action: ProbeDumpRawUserRecordsAction
  ) extends ProcedureActionCall {
    override def execute(): org.goldenport.Consequence[OperationResponse] = {
      given ExecutionContext = executionContext
      val records = _stored_records(UserAccountQuery.collectionId)
      val rows = records.map { r =>
        Record.dataAuto(
          "id" -> r.getString("id").getOrElse("<none>"),
          "email" -> r.getString("email").getOrElse("<none>"),
          "keys" -> r.fields.map(_.key).mkString(",")
        )
      }
      println("RAW-USER-RECORDS=" + rows.map(_.asMap).mkString(" | "))
      org.goldenport.Consequence.success(OperationResponse.create(Record.data("count" -> rows.size.toString)))
    }
  }

  private final case class ProbeTypedUserLoadActionCall(
    core: ActionCall.Core,
    override val action: ProbeTypedUserLoadAction
  ) extends ProcedureActionCall {
    override def execute(): org.goldenport.Consequence[OperationResponse] = {
      given ExecutionContext = executionContext
      val user =
        EntityStore
          .standard()
          .load[org.simplemodeling.textus.useraccount.entity.UserAccount](action.userid)
          .flatMap(x => org.goldenport.Consequence.successOrEntityNotFound(x)(action.userid))
          .TAKE
      org.goldenport.Consequence.success(
        OperationResponse(
          Record.data(
            "userAccountId" -> user.id.print,
            "authenticated" -> true
          )
        )
      )
    }
  }

  private final case class ProbeRawUserLookupProcedureActionCall(
    core: ActionCall.Core,
    override val action: ProbeRawUserLookupProcedureAction
  ) extends ProcedureActionCall {
    override def execute(): org.goldenport.Consequence[OperationResponse] = {
      given ExecutionContext = executionContext
      val records = _stored_records(UserAccountQuery.collectionId)
      val ids = records
        .filter(_.getString("email").contains(action.email))
        .map(_.getAsC[EntityId]("id").flatMap(x => org.goldenport.Consequence.successOrPropertyNotFound("id", x)).TAKE)
      val user = EntityStore
        .standard()
        .load[org.simplemodeling.textus.useraccount.entity.UserAccount](ids.head)
        .flatMap(x => org.goldenport.Consequence.successOrEntityNotFound(x)(ids.head))
        .TAKE
      org.goldenport.Consequence.success(
        OperationResponse(
          Record.data(
            "userAccountId" -> user.id.print,
            "authenticated" -> true
          )
        )
      )
    }
  }

  private final case class ProbeRawUserLookupLoginActionCall(
    core: ActionCall.Core,
    override val action: ProbeRawUserLookupLoginAction
  ) extends FunctionalActionCall
      with ActionCall.Core.Holder
      with org.goldenport.cncf.action.ActionCallFeaturePart {
    protected def build_Program =
      for
        user <- exec_from(_raw_user_by_email(action.email)(using executionContext))
      yield
        OperationResponse(
          Record.data(
            "userAccountId" -> user.id.print,
            "authenticated" -> true
          )
        )

    private def _raw_user_by_email(email: String)(using ExecutionContext): org.goldenport.Consequence[org.simplemodeling.textus.useraccount.entity.UserAccount] =
      for
        records <- _raw_records(UserAccountQuery.collectionId)
        ids <- records.filter(_.getString("email").contains(email)).traverse(_entity_id_of)
        users <- ids.traverse(id =>
          EntityStore
            .standard()
            .load[org.simplemodeling.textus.useraccount.entity.UserAccount](id)(using summon, executionContext)
            .flatMap(x => org.goldenport.Consequence.successOrEntityNotFound(x)(id))
        )
        user <- users.headOption match
          case Some(u) => org.goldenport.Consequence.success(u)
          case None => org.goldenport.Consequence.entityNotFound(s"user account not found by email: $email")
      yield user

    private def _raw_records(collectionid: org.simplemodeling.model.datatype.EntityCollectionId)(using ExecutionContext): org.goldenport.Consequence[Vector[Record]] =
      org.goldenport.Consequence(_stored_records(collectionid)(using executionContext))

    private def _entity_id_of(record: Record): org.goldenport.Consequence[EntityId] =
      record.getAsC[EntityId]("id").flatMap(x => org.goldenport.Consequence.successOrPropertyNotFound("id", x))
  }

  private final case class ProbeRawLookupLoginActionCall(
    core: ActionCall.Core,
    override val action: ProbeRawLookupLoginAction
  ) extends FunctionalActionCall
      with ActionCall.Core.Holder
      with org.goldenport.cncf.action.ActionCallFeaturePart {
    protected def build_Program =
      for
        user <- exec_from(_raw_user_by_email(action.email)(using executionContext))
        credential <- exec_from(_raw_credential_by_user_and_password(user.id, _password_hash(action.password))(using executionContext))
        patch <- exec_from(UserAccountUpdateEntity.createC(Record.dataAuto("lastLoginAt" -> "2026-04-07T00:00:00Z")))
        _ <- entity_update(user.id, patch)
        loaded <- exec_from(
          EntityStore
            .standard()
            .load[org.simplemodeling.textus.useraccount.entity.UserAccount](user.id)(using summon, executionContext)
            .flatMap(x => org.goldenport.Consequence.successOrEntityNotFound(x)(user.id))
        )
        _ <- exec_from {
          component
            .flatMap(_.entitySpace.entityOption[Any](UserAccountQuery.collectionId.name))
            .flatMap(_.storage.memoryRealm)
            .foreach(_.put(loaded))
          org.goldenport.Consequence.unit
        }
      yield
        OperationResponse(
          Record.data(
            "userAccountId" -> user.id.print,
            "credentialId" -> credential.id.print,
            "authenticated" -> true
          )
        )

    private def _raw_user_by_email(email: String)(using ExecutionContext): org.goldenport.Consequence[org.simplemodeling.textus.useraccount.entity.UserAccount] =
      for
        records <- _raw_records(UserAccountQuery.collectionId)
        ids <- records
          .filter(_.getString("email").contains(email))
          .traverse(_entity_id_of)
        users <- ids.traverse(id =>
          EntityStore
            .standard()
            .load[org.simplemodeling.textus.useraccount.entity.UserAccount](id)(using summon, executionContext)
            .flatMap(x => org.goldenport.Consequence.successOrEntityNotFound(x)(id))
        )
        user <- users.headOption match
          case Some(u) => org.goldenport.Consequence.success(u)
          case None => org.goldenport.Consequence.entityNotFound(s"user account not found by email: $email")
      yield user

    private def _raw_credential_by_user_and_password(
      userid: EntityId,
      hashedpassword: String
    )(using ExecutionContext): org.goldenport.Consequence[org.simplemodeling.textus.useraccount.entity.Credential] =
      for
        records <- _raw_records(org.simplemodeling.textus.useraccount.entity.query.Credential.collectionId)
        ids <- records
          .filter(r =>
            r.getString("userAccountId").contains(userid.print) &&
              r.getString("passwordHash").contains(hashedpassword)
          )
          .traverse(_entity_id_of)
        credentials <- ids.traverse(id =>
          EntityStore
            .standard()
            .load[org.simplemodeling.textus.useraccount.entity.Credential](id)(using summon, executionContext)
            .flatMap(x => org.goldenport.Consequence.successOrEntityNotFound(x)(id))
        )
        credential <- credentials.headOption match
          case Some(c) => org.goldenport.Consequence.success(c)
          case None => org.goldenport.Consequence.securityPermissionDenied("invalid credentials")
      yield credential

    private def _raw_records(collectionid: org.simplemodeling.model.datatype.EntityCollectionId)(using ExecutionContext): org.goldenport.Consequence[Vector[Record]] =
      org.goldenport.Consequence(_stored_records(collectionid)(using executionContext))

    private def _entity_id_of(record: Record): org.goldenport.Consequence[EntityId] =
      record.getAsC[EntityId]("id").flatMap(x => org.goldenport.Consequence.successOrPropertyNotFound("id", x))
  }

}
