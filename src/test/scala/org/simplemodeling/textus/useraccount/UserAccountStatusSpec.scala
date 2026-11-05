package org.simplemodeling.textus.useraccount
import org.goldenport.Consequence
import cats.~>
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
import org.goldenport.cncf.action.{Action, ActionCall, ProcedureActionCall}
import org.goldenport.cncf.datastore.DataStore
import org.goldenport.cncf.entity.EntityStore
import org.goldenport.cncf.entity.EntityQuery
import org.goldenport.cncf.event.EventEngine
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.cli.RunMode
import org.goldenport.cncf.context.{EntitySpaceContext, ExecutionContext, Principal, PrincipalId, RuntimeContext, SecurityContext}
import org.goldenport.cncf.directive.Query
import org.goldenport.cncf.path.AliasResolver
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.unitofwork.{CommitRecorder, UnitOfWork, UnitOfWorkInterpreter, UnitOfWorkOp}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.goldenport.datatype.{EmailAddress, Identifier, I18nTitle, Name, ObjectId, PhoneNumber}
import org.simplemodeling.model.datatype.EntityId
import org.simplemodeling.model.directive.{Condition, Update}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalacheck.{Gen, Prop, Test}
import org.simplemodeling.model.value.{AuditAttributes, ContentAttributes, ContextualAttributes, DescriptiveAttributes, LifecycleAttributes, MediaAttributes, NameAttributes, PublicationAttributes, ResourceAttributes, SecurityAttributes}
import org.simplemodeling.textus.useraccount.entity.{AccessSession => AccessSessionEntity, UserAccount => UserAccountEntity}
import org.simplemodeling.textus.useraccount.entity.create.{AccessSession => AccessSessionCreateEntity, UserAccount => UserAccountCreateEntity}
import org.simplemodeling.textus.useraccount.entity.query.{AccessSession => AccessSessionQuery, UserAccount => UserAccountQuery}
import org.simplemodeling.textus.useraccount.entity.create.UserAccount.given
import org.simplemodeling.textus.useraccount.datatype.{UserAccountLoginName, UserAccountSuspendedBy, UserAccountSuspensionReason, UserAccountTokenHash}

/*
 * @since   Apr.  6, 2026
 *  version Apr. 25, 2026
 *  version Aug.  5, 2026
 *  version Oct. 31, 2026
 * @version Nov.  5, 2026
 * @author  ASAMI, Tomoharu
 */
final class UserAccountStatusSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _lifecycle_attributes: LifecycleAttributes =
    LifecycleAttributes(
      java.time.Instant.EPOCH,
      java.time.Instant.EPOCH,
      Identifier("system"),
      Identifier("system"),
      org.simplemodeling.model.statemachine.PostStatus.default,
      org.simplemodeling.model.statemachine.Aliveness.default
    )

  "ComponentFactory status policy" should {
    "expose the generated status contract" which {
      "expose the CML status vocabulary, operation types, and transition topology" in {
      Given("the account status powertype and state machine generated from CML")
      val component = new UserAccountComponent()

      When("the generated model contract is inspected")
      val lifecycle = component.stateMachineDefinitions.find(_.name == "status").getOrElse(
        fail("account status state-machine metadata is missing")
      )
      val transitions = component.stateMachineTransitionRules.flatMap { rule =>
        for {
          from <- rule.fromState
          to <- rule.toState
        } yield from -> to
      }.toSet
      val updatestatus = component.operationDefinitions.find(_.name == "updateUserStatus").flatMap(
        _.parameters.find(_.name == "status")
      ).getOrElse(fail("updateUserStatus status metadata is missing"))
      val liststatus = component.operationDefinitions.find(_.name == "listUserAccounts").flatMap(
        _.parameters.find(_.name == "status")
      ).getOrElse(fail("listUserAccounts status metadata is missing"))

      Then("the generated powertype preserves the external and datastore contracts")
      UserAccountStatus.from("provisional") shouldBe Some(UserAccountStatus.provisional)
      UserAccountStatus.fromDbValue(0) shouldBe Some(UserAccountStatus.provisional)
      UserAccountStatus.fromDbValue(3) shouldBe Some(UserAccountStatus.suspended)
      UserAccountStatus.from("active") shouldBe None

      And("entity transitions and matching operation fields use the same status contract")
      lifecycle.states shouldBe Vector("provisional", "registered", "formal", "suspended")
      transitions shouldBe Set(
        "provisional" -> "formal",
        "provisional" -> "suspended",
        "registered" -> "suspended",
        "formal" -> "suspended",
        "suspended" -> "registered"
      )
      updatestatus.datatype shouldBe "UserAccountStatus"
      liststatus.datatype shouldBe "UserAccountStatus"
      }
    }

    "parse and validate account status values" which {
      "parse declared states" in {
        Given("the names of all declared account states")
        val names = Vector("provisional", "registered", "formal", "suspended")

        When("each declared state name is parsed")
        val parsed = names.map(ComponentFactory.parseStatus(_).toOption)

        Then("each name resolves to its corresponding status")
        parsed shouldBe Vector(
          Some(UserAccountStatus.provisional),
          Some(UserAccountStatus.registered),
          Some(UserAccountStatus.formal),
          Some(UserAccountStatus.suspended)
        )
      }

      "decode datastore db values" in {
        Given("the datastore values for each declared account state")
        val values = Vector[Any](0, 1, "2", 3L)

        When("each datastore value is decoded")
        val decoded = values.map(summon[org.goldenport.convert.ValueReader[UserAccountStatus]].read)

        Then("the decoded values preserve the declared state order")
        decoded shouldBe Vector(
          Some(UserAccountStatus.provisional),
          Some(UserAccountStatus.registered),
          Some(UserAccountStatus.formal),
          Some(UserAccountStatus.suspended)
        )
      }

      "reject unknown states" in {
        Given("status names outside the declared vocabulary")
        val names = Vector("active", "deleted")

        When("each unknown name is parsed")
        val parsed = names.map(ComponentFactory.parseStatus(_).toOption.isDefined)

        Then("none of the unknown names resolves to a status")
        parsed shouldBe Vector(false, false)
      }
    }

    "enforce account lifecycle rules" which {
      "allow declared lifecycle transitions and idempotent same-state updates" in {
        Given("all account states, five declared state-changing edges and the native idempotent same-state policy")
        val states = Vector(
          UserAccountStatus.provisional,
          UserAccountStatus.registered,
          UserAccountStatus.formal,
          UserAccountStatus.suspended
        )
        val declared = Set(
          UserAccountStatus.provisional -> UserAccountStatus.formal,
          UserAccountStatus.provisional -> UserAccountStatus.suspended,
          UserAccountStatus.registered -> UserAccountStatus.suspended,
          UserAccountStatus.formal -> UserAccountStatus.suspended,
          UserAccountStatus.suspended -> UserAccountStatus.registered
        )

        When("every state pair and generated state pairs are checked against the native lifecycle policy")
        val outcomes = for {
          from <- states
          to <- states
        } yield ComponentFactory.requireTransition(from, to).isSuccess == (from == to || declared.contains(from -> to))
        val property = Prop.forAll(Gen.oneOf(states), Gen.oneOf(states)) { (from, to) =>
          ComponentFactory.requireTransition(from, to).isSuccess == (from == to || declared.contains(from -> to))
        }
        val result = Test.check(Test.Parameters.default, property)

        Then("only the five state-changing edges and four idempotent identity pairs are admitted across all sixteen pairs and property checks")
        outcomes should have size 16
        outcomes should contain only true
        withClue(result.toString) { result.passed shouldBe true }
      }

      "allow authentication only for loginable states" in {
        Given("the four account lifecycle states")
        val states = Vector(
          UserAccountStatus.registered,
          UserAccountStatus.formal,
          UserAccountStatus.provisional,
          UserAccountStatus.suspended
        )

        When("each state is checked for authentication eligibility")
        val loginable = states.map(ComponentFactory.requireAuthenticatable(_).toOption.isDefined)

        Then("only registered and formal states are loginable")
        loginable shouldBe Vector(true, true, false, false)
      }

      "map account status into common activation status" in {
        Given("each account lifecycle status")
        val states = Vector(
          UserAccountStatus.provisional,
          UserAccountStatus.registered,
          UserAccountStatus.formal,
          UserAccountStatus.suspended
        )

        When("each account status is mapped to activation status")
        val activationstatuses = states.map(ComponentFactory.activationStatusForUserAccountStatus)

        Then("the common activation vocabulary reflects lifecycle semantics")
        activationstatuses shouldBe Vector(
          org.simplemodeling.model.statemachine.ActivationStatus.Inactive,
          org.simplemodeling.model.statemachine.ActivationStatus.Active,
          org.simplemodeling.model.statemachine.ActivationStatus.Active,
          org.simplemodeling.model.statemachine.ActivationStatus.Deactivated
        )
      }

      "require a non-empty promotion proof token" in {
        Given("a meaningful token and blank token candidates")
        val tokens = Vector("verified-email", "", "   ")

        When("each promotion token is validated")
        val accepted = tokens.map(ComponentFactory.requirePromotionProofToken(_).toOption.isDefined)

        Then("only the meaningful token is accepted")
        accepted shouldBe Vector(true, false, false)
      }
    }

    "authorize management operations" which {
      "require management privilege for management operations" in {
        Given("user and application-content-manager execution contexts")
        val usercontext = ExecutionContext.test(SecurityContext.Privilege.User)
        val managercontext = ExecutionContext.test(SecurityContext.Privilege.ApplicationContentManager)

        When("the management privilege is checked in each context")
        val userallowed = ComponentFactory.requireManagementPrivilege(using usercontext).toOption.isDefined
        val managerallowed = ComponentFactory.requireManagementPrivilege(using managercontext).toOption.isDefined

        Then("only the manager context is accepted")
        userallowed shouldBe false
        managerallowed shouldBe true
      }

      "use manager-only entity authorization for management operations" in {
        Given("user and application-content-manager execution contexts")
        val usercontext = ExecutionContext.test(SecurityContext.Privilege.User)
        val managercontext = ExecutionContext.test(SecurityContext.Privilege.ApplicationContentManager)
        val request = org.goldenport.record.Record()

        When("the list operation is authorized in each context")
        val userallowed = ComponentFactory.authorizeUserAccountEntityOperation(
          "listUserAccounts", request, "UserAccount"
        )(using usercontext).toOption.isDefined
        val managerallowed = ComponentFactory.authorizeUserAccountEntityOperation(
          "listUserAccounts", request, "UserAccount"
        )(using managercontext).toOption.isDefined

        Then("only the manager context is accepted")
        userallowed shouldBe false
        managerallowed shouldBe true
      }
    }

    "build list-query and account validation directives" which {
      "carry pagination controls into list query directives" in {
        Given("a user-account query condition and pagination controls")
        val condition = org.simplemodeling.textus.useraccount.entity.query.UserAccount(
        id = Condition.any[EntityId],
        name = Condition.any[Name],
        title = Condition.any[I18nTitle],
        email = Condition.any[EmailAddress],
        loginName = Condition.any[UserAccountLoginName],
        emailVerifiedAt = Condition.any[java.time.Instant],
        phoneNumber = Condition.any[PhoneNumber],
        locale = Condition.any[java.util.Locale],
        timeZone = Condition.any[java.util.TimeZone],
        phoneVerifiedAt = Condition.any[java.time.Instant],
        lastLoginAt = Condition.any[java.time.Instant],
        passwordChangedAt = Condition.any[java.time.Instant],
        suspendedAt = Condition.any[java.time.Instant],
        suspendedBy = Condition.any[UserAccountSuspendedBy],
        suspensionReason = Condition.any[UserAccountSuspensionReason],
        status = Condition.any[UserAccountStatus]
        )

        When("the query plan is built")
        val query = Query.plan(
          condition,
          limit = Some(10),
          offset = Some(20)
        )

        Then("the query retains both pagination controls")
        Query.offsetOf(query) shouldBe Some(20)
        Query.limitOf(query) shouldBe Some(10)
      }

      "reject duplicate account emails" in {
        Given("an empty account collection and a collection containing a duplicate")
        val duplicated = Vector(null.asInstanceOf[org.simplemodeling.textus.useraccount.entity.UserAccount])

        When("email availability is checked against both collections")
        val available = ComponentFactory.requireEmailAvailable("alice@example.com", Vector.empty).toOption.isDefined
        val duplicatedavailable = ComponentFactory.requireEmailAvailable("alice@example.com", duplicated).toOption.isDefined

        Then("the empty collection accepts the email and the duplicate is rejected")
        available shouldBe true
        duplicatedavailable shouldBe false
      }

      "resolve current user id from the active working set" in {
        Given("a user execution context without a logged-in working-set entry")
        given ExecutionContext = ExecutionContext.test(SecurityContext.Privilege.User)

        When("the current logged-in user id is resolved")
        val currentuserid = ComponentFactory.currentLoggedInUserId()

        Then("no current user id is reported")
        currentuserid.toOption.isDefined shouldBe false
      }
    }

    "expose operation and aggregate metadata" which {
      "expose target entity metadata for changePassword" in {
        Given("the generated changePassword operation definition")
        When("the target entity metadata is read")
        val entityname = UserAccountComponent().operationDefinitions.find(_.name == "changePassword").flatMap(_.entityName)

        Then("the operation targets the UserAccount entity")
        entityname shouldBe Some("UserAccount")
      }

      "expose target entity metadata for getMyAccount" in {
        Given("the generated getMyAccount operation definition")
        When("the target entity metadata is read")
        val entityname = UserAccountComponent().operationDefinitions.find(_.name == "getMyAccount").flatMap(_.entityName)

        Then("the operation targets the UserAccount entity")
        entityname shouldBe Some("UserAccount")
      }

      "expose target entity metadata for management operations via service default" in {
        Given("the generated management operation definitions")
        When("the target entity metadata is read")
        val operationdefinitions = UserAccountComponent().operationDefinitions

        Then("each management operation targets the UserAccount entity")
        operationdefinitions.find(_.name == "updateUserStatus").flatMap(_.entityName) shouldBe Some("UserAccount")
        operationdefinitions.find(_.name == "deleteUserAccount").flatMap(_.entityName) shouldBe Some("UserAccount")
        operationdefinitions.find(_.name == "listUserAccounts").flatMap(_.entityName) shouldBe Some("UserAccount")
      }

      "expose aggregate and view definitions for user account profile composition" in {
        Given("the generated user-account component definitions")
        When("aggregate and view definitions are inspected")
        val component = UserAccountComponent()
        val useraccountaggregate = component.aggregateDefinitions.find(_.name == "user_account").getOrElse(fail("user_account aggregate missing"))

        Then("the profile aggregate and view are present")
        useraccountaggregate.members.exists(_.name == "user_profile") shouldBe true
        component.aggregateDefinitions.exists(_.name == "user_profile") shouldBe true
        component.viewDefinitions.exists(_.name == "user_profile") shouldBe true
      }

      "expose default access metadata for management operations via service policy" in {
        Given("the generated management operation definitions")
        When("the service access policies are read")
        val operationdefinitions = UserAccountComponent().operationDefinitions

        Then("management operations require the manager-only policy")
        operationdefinitions.find(_.name == "listUserAccounts").flatMap(_.access.map(_.policy)) shouldBe Some("manager_only")
        operationdefinitions.find(_.name == "updateUserStatus").flatMap(_.access.map(_.policy)) shouldBe Some("manager_only")
      }

      "expose authentication access metadata for user self-service operations" in {
        Given("the generated user self-service operation definitions")
        When("the service access policies are read")
        val operationdefinitions = UserAccountComponent().operationDefinitions

        Then("each operation exposes its declared access policy")
        operationdefinitions.find(_.name == "provisionalRegistration").flatMap(_.access.map(_.policy)) shouldBe Some("anonymous_only")
        operationdefinitions.find(_.name == "register").flatMap(_.access.map(_.policy)) shouldBe Some("anonymous_only")
        operationdefinitions.find(_.name == "login").flatMap(_.access.map(_.policy)) shouldBe Some("anonymous_only")
        operationdefinitions.find(_.name == "refreshAccessToken").flatMap(_.access.map(_.policy)) shouldBe Some("public")
        operationdefinitions.find(_.name == "logout").flatMap(_.access.map(_.policy)) shouldBe Some("owner_or_manager")
        operationdefinitions.find(_.name == "logoutAll").flatMap(_.access.map(_.policy)) shouldBe Some("owner_or_manager")
        operationdefinitions.find(_.name == "changePassword").flatMap(_.access.map(_.policy)) shouldBe Some("owner_or_manager")
        operationdefinitions.find(_.name == "verifyMyEmail").flatMap(_.access.map(_.policy)) shouldBe Some("owner_or_manager")
        operationdefinitions.find(_.name == "verifyMyPhone").flatMap(_.access.map(_.policy)) shouldBe Some("owner_or_manager")
        operationdefinitions.find(_.name == "getMyAccount").flatMap(_.access.map(_.policy)) shouldBe Some("owner_or_manager")
      }

      "keep refreshAccessToken public while token-family safety is enforced by runtime session checks" in {
        Given("the generated refreshAccessToken operation definition")
        When("its access policy and target entity are read")
        val refresh = UserAccountComponent().operationDefinitions.find(_.name == "refreshAccessToken").getOrElse(fail("refreshAccessToken metadata missing"))

        Then("refreshAccessToken is public and does not target an entity")
        refresh.access.map(_.policy) shouldBe Some("public")
        refresh.entityName shouldBe None
      }
    }

    "restore account identity from principal attributes" which {
      "preserve the complete identity in canonical and historical principal references" in {
        Given("a saved account identity and canonical and historical principal attributes")
        val fixture = _runtime_fixture()
        val expected = EntityId.restore(
          "test", "legacy",
          org.simplemodeling.model.datatype.EntityCollectionId("test", "legacy", "account"),
          java.time.Instant.ofEpochMilli(123456789), "principal_1"
        ).TAKE
        val references = Vector(expected.print, "test-legacy-entity-account-123456789-principal_1")

        When("each authenticated principal resolves its account identity")
        val restored = references.map { reference =>
          val context = _execution_context(fixture, _security_context(
            "principal_1", SecurityContext.Privilege.User,
            withaccesstoken = false, extraattributes = Map("userAccountId" -> reference)
          ))
          ComponentFactory.currentLoggedInUserId()(using context).toOption
        }

        Then("both representations preserve the collection, timestamp, entropy and account identity")
        restored shouldBe Vector(Some(expected), Some(expected))
      }

      "reject malformed historical principal references without throwing or issuing a replacement identity" in {
        Given("malformed labels, timestamp, entropy and trailing fields with no working-set account")
        ComponentFactory.resetLoginWorkingSetForTest()
        val fixture = _runtime_fixture()
        val references = Vector(
          "test-legacy-entity-account-not_a_timestamp-principal_1",
          "test-legacy-entity-account-999999999999999999999999-principal_1",
          "test-legacy-entity-1account-123456789-principal_1",
          "1test-legacy-entity-account-123456789-principal_1",
          "test-legacy-entity-account-123456789-principal_1-trailing",
          "test-legacy-entity-account-123456789-principal.1",
          "test-legacy-entity-account-123456789-"
        )

        When("each authenticated principal requests its account identity")
        val restored = references.map { reference =>
          val context = _execution_context(fixture, _security_context(
            "principal_1", SecurityContext.Privilege.User,
            withaccesstoken = false, extraattributes = Map("userAccountId" -> reference)
          ))
          ComponentFactory.currentLoggedInUserId()(using context)
        }

        Then("every malformed representation returns a structured failure")
        restored.map(_.isSuccess) shouldBe Vector.fill(references.size)(false)
      }
    }

    "authorize direct action execution" which {
      "enforce anonymous-only authorization during direct action execution" in {
        Given("a component with anonymous and authenticated execution contexts")
        val component = _component()
        val fixture = _runtime_fixture()
        val anonymousctx = _execution_context(
          fixture,
          _security_context("anonymous", SecurityContext.Privilege.User, withaccesstoken = false, extraattributes = Map("anonymous" -> "true"))
        )
        val authenticatedctx = _execution_context(
          fixture,
          _security_context("plain_user_principal", SecurityContext.Privilege.User)
        )

        When("the register action is executed from both contexts")
        val anonymousresult = _execute(
          component,
          anonymousctx,
          _dummy_action(
            "User",
            "register",
            "email" -> "anon@example.com",
            "password" -> "secret"
          )
        ).toOption.isDefined

        val authenticatedresult = _execute(
          component,
          authenticatedctx,
          _dummy_action(
            "User",
            "register",
            "email" -> "auth@example.com",
            "password" -> "secret"
          )
        ).toOption.isDefined

        Then("only the anonymous context is authorized")
        anonymousresult shouldBe true
        authenticatedresult shouldBe false
      }

      "enforce owner-or-manager authorization for logout during direct action execution" in {
        Given("a seeded account, a persisted active access session bound to the manager token, and an anonymous context")
        val component = _component()
        val fixture = _runtime_fixture(component)
        val userid = _fixture_entity_id("test", "logout", UserAccountQuery.collectionId)
        val token = "status-spec-logout-token"
        val managerctx = _execution_context(
          fixture,
          _security_context("manager_principal", SecurityContext.Privilege.ApplicationContentManager,
            extraattributes = Map("accessToken" -> token))
        )
        val anonymousctx = _execution_context(
          fixture,
          _security_context("anonymous", SecurityContext.Privilege.User, withaccesstoken = false, extraattributes = Map("anonymous" -> "true"))
        )
        given ExecutionContext = managerctx
        managerctx.entitySpace.entityOption(UserAccountQuery.collectionId)
          .flatMap(_.descriptor.revisionBinding) should not be empty
        _seed_user_account(userid, "logout_principal", "logout@example.com").toOption.isDefined shouldBe true
        _require_persisted_logout_account(userid, "before access-session creation")
        val sessionid = _seed_access_session(userid, "manager_principal", token).TAKE
        _require_persisted_logout_account(userid, "after access-session creation")
        val initialsession = _stored_access_session(sessionid)
        val initialentity = EntityStore.standard().load[AccessSessionEntity](sessionid).TAKE
          .getOrElse(fail("the initial persisted access session is missing"))
        initialentity.id shouldBe sessionid
        initialentity.userAccountId shouldBe userid
        initialentity.expiresAt shouldBe java.time.Instant.parse("2099-01-01T00:00:00Z")
        initialentity.revokedAt shouldBe empty
        val admission = ComponentFactory.addLoggedInUserForTest(userid)(using managerctx)
        admission match {
          case failure: Consequence.Failure[_] =>
            fail(s"Logout fixture working-set admission failed: ${failure.conclusion}")
          case _ =>
            admission.toOption.isDefined shouldBe true
        }

        val logoutaction = component.logic.makeOperationRequest(
          _request("User", "logout", "userAccountId" -> userid.print)
        ).TAKE match {
          case action: org.goldenport.cncf.action.Action => action
          case other => fail(s"Native logout did not resolve to an Action: ${other.getClass.getSimpleName}")
        }

        When("the anonymous context attempts logout against the active session")
        val anonymousresult = _execute(
          component,
          anonymousctx,
          logoutaction
        ).toOption.isDefined

        Then("anonymous logout is rejected without changing the persisted session")
        anonymousresult shouldBe false
        _stored_access_session(sessionid) shouldBe initialsession

        When("the manager logs out using the matching active access token")
        val managerresult = _execute(
          component,
          managerctx,
          logoutaction
        )

        Then("the manager succeeds and the persisted access session is revoked")
        managerresult match {
          case failure: Consequence.Failure[_] =>
            fail(s"Public logout failed: ${failure.conclusion}".replace(token, "<redacted>"))
          case _ =>
            managerresult.toOption.isDefined shouldBe true
        }
        val revokedentity = EntityStore.standard().load[AccessSessionEntity](sessionid).TAKE
          .getOrElse(fail("the persisted access session is missing after logout"))
        revokedentity.id shouldBe sessionid
        revokedentity.userAccountId shouldBe userid
        revokedentity.expiresAt shouldBe initialentity.expiresAt
        revokedentity.revokedAt should not be empty
      }

      "enforce owner-or-manager authorization for logoutAll during direct action execution" in {
        Given("a seeded account and manager and anonymous execution contexts")
        val component = _component()
        val fixture = _runtime_fixture()
        val userid = _fixture_entity_id("test", "logout_all", UserAccountQuery.collectionId)
        val managerctx = _execution_context(
          fixture,
          _security_context("manager_principal", SecurityContext.Privilege.ApplicationContentManager)
        )
        val anonymousctx = _execution_context(
          fixture,
          _security_context("anonymous", SecurityContext.Privilege.User, withaccesstoken = false, extraattributes = Map("anonymous" -> "true"))
        )
        given ExecutionContext = managerctx
        _seed_user_account(userid, "logout_all_principal", "logout-all@example.com").toOption.isDefined shouldBe true

        When("logoutAll is executed from manager and anonymous contexts")
        val managerresult = _execute(
          component,
          managerctx,
          _dummy_action("User", "logoutAll", "userAccountId" -> userid.print)
        ).toOption.isDefined

        val anonymousresult = _execute(
          component,
          anonymousctx,
          _dummy_action("User", "logoutAll", "userAccountId" -> userid.print)
        ).toOption.isDefined

        Then("the manager is authorized and the anonymous context is rejected")
        managerresult shouldBe true
        anonymousresult shouldBe false
      }

      "enforce owner-or-manager authorization during direct action execution" in {
        Given("a seeded account and owner and other-user execution contexts")
        val component = _component()
        val fixture = _runtime_fixture()
        val userid = _fixture_entity_id("test", s"owner_${System.nanoTime}", UserAccountQuery.collectionId)
        val ownerctx = _execution_context(fixture, _security_context(userid.print, SecurityContext.Privilege.User))
        val otherctx = _execution_context(fixture, _security_context("other_principal", SecurityContext.Privilege.User))
        given ExecutionContext = ownerctx
        _seed_user_account(userid, "owner_principal", "owner@example.com").toOption.isDefined shouldBe true
        ComponentFactory.authorizeUserAccountEntityOperation(
          "changePassword",
          org.goldenport.record.Record.dataAuto("userAccountId" -> userid.print),
          "UserAccount"
        ).toOption.isDefined shouldBe true

        When("changePassword is executed from owner and other-user contexts")
        val ownerresult = _execute(
          component,
          ownerctx,
          _dummy_action(
            "User",
            "changePassword",
            "userAccountId" -> userid.print,
            "currentPassword" -> "secret",
            "newPassword" -> "secret-2"
          )
        ).toOption.isDefined

        val otherresult = _execute(
          component,
          otherctx,
          _dummy_action(
            "User",
            "changePassword",
            "userAccountId" -> userid.print,
            "currentPassword" -> "secret",
            "newPassword" -> "blocked"
          )
        ).toOption.isDefined

        Then("the owner is authorized and the other user is rejected")
        ownerresult shouldBe true
        otherresult shouldBe false
      }

      "authorize an account owner from the stable public principal id without datastore lookup" in {
        Given("an account id with a stable public principal id")
        val fixture = _runtime_fixture()
        val publicprincipalid = s"public_owner_${System.nanoTime}"
        val userid = _fixture_entity_id(
          UserAccountQuery.collectionId.major,
          UserAccountQuery.collectionId.minor,
          UserAccountQuery.collectionId,
          entropy = publicprincipalid
        )
        val ownerctx = _execution_context(
          fixture,
          _security_context(publicprincipalid, SecurityContext.Privilege.User)
        )

        When("owner authorization is checked against the stable principal id")
        val authorization = ComponentFactory.authorizeOwnerOrManagerUserAccount(
          org.goldenport.record.Record.dataAuto("userAccountId" -> userid.print),
          org.goldenport.cncf.operation.CmlOperationAccess("owner_or_manager")
        )(using ownerctx)

        Then("the owner is authorized without a datastore lookup")
        authorization shouldBe Consequence.unit
      }

      "enforce manager-only authorization during direct action execution" in {
        Given("a component with manager and ordinary-user execution contexts")
        val component = _component()
        val fixture = _runtime_fixture()
        val managerctx = _execution_context(fixture, _security_context("manager_principal", SecurityContext.Privilege.ApplicationContentManager))
        val userctx = _execution_context(fixture, _security_context("plain_user_principal", SecurityContext.Privilege.User))

        When("the list operation is executed from both contexts")
        val managerresult = _execute(
          component,
          managerctx,
          _dummy_action("Management", "listUserAccounts")
        ).toOption.isDefined

        val userresult = _execute(
          component,
          userctx,
          _dummy_action("Management", "listUserAccounts")
        ).toOption.isDefined

        Then("the manager is authorized and the ordinary user is rejected")
        managerresult shouldBe true
        userresult shouldBe false
      }

      "accept self-service verification actions for the current user" in {
        Given("a seeded account and its owner execution context")
        val component = _component()
        val fixture = _runtime_fixture()
        val userid = _fixture_entity_id("test", s"verified_${System.nanoTime}", UserAccountQuery.collectionId)
        val ownerctx = _execution_context(fixture, _security_context(userid.print, SecurityContext.Privilege.User))
        given ExecutionContext = ownerctx
        _seed_user_account(userid, "verified_owner_principal", "verified@example.com").toOption.isDefined shouldBe true

        When("email and phone verification actions are executed for the owner")
        val emailresult = _execute(
          component,
          ownerctx,
          _dummy_action(
            "User",
            "verifyMyEmail",
            "userAccountId" -> userid.print,
            "proofToken" -> "email-proof"
          )
        ).toOption.isDefined

        val phoneresult = _execute(
          component,
          ownerctx,
          _dummy_action(
            "User",
            "verifyMyPhone",
            "userAccountId" -> userid.print,
            "phoneNumber" -> "+819012345678",
            "proofToken" -> "phone-proof"
          )
        ).toOption.isDefined

        Then("both self-service verification actions are accepted")
        emailresult shouldBe true
        phoneresult shouldBe true
      }
    }

    "build status update directives" which {
      "build status update fields with synchronized activation status" in {
        Given("a manager execution context and a suspended status with a reason")
        given ExecutionContext = ExecutionContext.test(SecurityContext.Privilege.ApplicationContentManager)

        When("the suspended status update fields are built")
        val changes = ComponentFactory.statusUpdateFields(UserAccountStatus.suspended, Some("policy_violation"))

        Then("status, suspension metadata, and activation status are synchronized")
        changes.status shouldBe Update.set(UserAccountStatus.suspended)
        changes.suspendedBy.isSet shouldBe true
        changes.suspensionReason shouldBe Update.set(UserAccountSuspensionReason("policy_violation"))
        changes.suspendedAt.isSet shouldBe true
        changes.resourceAttributes.activationStatus shouldBe Update.set(org.simplemodeling.model.statemachine.ActivationStatus.Deactivated)
      }

      "clear suspension fields when status is restored" in {
        Given("a manager execution context and a registered status")
        given ExecutionContext = ExecutionContext.test(SecurityContext.Privilege.ApplicationContentManager)

        When("the registered status update fields are built")
        val changes = ComponentFactory.statusUpdateFields(UserAccountStatus.registered)

        Then("suspension metadata is cleared and activation is restored")
        changes.status shouldBe Update.set(UserAccountStatus.registered)
        changes.suspendedAt shouldBe Update.setNull
        changes.suspendedBy shouldBe Update.setNull
        changes.suspensionReason shouldBe Update.setNull
        changes.resourceAttributes.activationStatus shouldBe Update.set(org.simplemodeling.model.statemachine.ActivationStatus.Active)
      }
    }
  }

  private def _fixture_entity_id(
    major: String,
    minor: String,
    collectionid: org.simplemodeling.model.datatype.EntityCollectionId,
    entropy: String = "fixture"
  ): EntityId =
    EntityId.bridgeFromParts(major, minor, collectionid, java.time.Instant.EPOCH, entropy).TAKE

  private def _request(
    service: String,
    operation: String,
    properties: (String, Any)*
  ): Request =
    Request.ofService(
      service,
      operation,
      properties = properties.toList.map((k, v) => Property(k, v, None))
    )

  private def _execute(
    component: Component,
    ctx: ExecutionContext,
    action: org.goldenport.cncf.action.Action
  ): Consequence[OperationResponse] = {
    val call = component.logic.createActionCall(action, ctx)
    component.actionEngine.execute(call)
  }

  private def _component(): Component = {
    val subsystem = Subsystem(
      name = "textus-user-account-test",
      configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty),
      aliasResolver = AliasResolver.empty,
      runMode = RunMode.Command
    )
    val params = ComponentCreate(
      subsystem = subsystem,
      origin = ComponentOrigin.Builtin
    )
    val component = GeneratedDomainComponentLoader.create(params).head
    subsystem.add(Vector(component))
    subsystem.components.find(_.name == component.name).getOrElse(component)
  }

  private def _runtime_fixture(): RuntimeFixture =
    RuntimeFixture(ExecutionContext.create().scope.core)

  private def _runtime_fixture(component: Component): RuntimeFixture =
    // Native creation initializes the required revision through the generated
    // component descriptor; a bare test EntitySpace has no revision binding.
    RuntimeFixture(ExecutionContext.create().scope.core.copy(
      entityspace = Some(EntitySpaceContext(component.entitySpace))
    ))

  private def _execution_context(
    fixture: RuntimeFixture,
    security: SecurityContext
  ): ExecutionContext = {
    val base = ExecutionContext.create()
    val eventengine = EventEngine.noop(DataStore.noop())
    lazy val context: ExecutionContext = _with_security(ExecutionContext.withRuntimeContext(base, runtime), security)
    lazy val uow: UnitOfWork = new UnitOfWork(context, eventengine, CommitRecorder.noop)
    lazy val interpreter: UnitOfWorkInterpreter = new UnitOfWorkInterpreter(uow)
    lazy val idinterpreter = new (UnitOfWorkOp ~> Consequence) {
      def apply[A](fa: UnitOfWorkOp[A]): Consequence[A] =
        Consequence(interpreter.execute(fa))
    }
    lazy val runtime: RuntimeContext = new RuntimeContext(
      core = fixture.core,
      unitOfWorkSupplier = () => uow,
      unitOfWorkInterpreterFn = idinterpreter,
      commitAction = uowarg => {
        val _ = uowarg.commit()
        ()
      },
      abortAction = uowarg => {
        val _ = uowarg.rollback()
        ()
      },
      disposeAction = _ => (),
      token = "textus-user-account-action-runtime"
    )
    context
  }

  private def _with_security(
    ctx: ExecutionContext,
    security: SecurityContext
  ): ExecutionContext =
    ExecutionContext.withSecurityContext(ctx, security)

  private def _security_context(
    principalid: String,
    privilege: SecurityContext.Privilege,
    withaccesstoken: Boolean = true,
    extraattributes: Map[String, String] = Map.empty
  ): SecurityContext =
    SecurityContext(
      principal = new Principal {
        def id: PrincipalId = PrincipalId(principalid)
        def attributes: Map[String, String] =
          privilege.attributes ++
            (if (withaccesstoken) Map("access_token" -> s"token-$principalid") else Map.empty) ++
            extraattributes
      },
      capabilities = privilege.capabilities,
      level = privilege.level
    )

  private def _seed_user_account(
    id: EntityId,
    ownerprincipalid: String,
    email: String
  )(using ExecutionContext): Consequence[Unit] = {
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
      loginName = None,
      emailVerifiedAt = None,
      phoneNumber = None,
      locale = None,
      timeZone = None,
      phoneVerifiedAt = None,
      lastLoginAt = None,
      passwordChangedAt = None,
      suspendedAt = None,
      suspendedBy = None,
      suspensionReason = None,
      status = UserAccountStatus.registered
    )
    EntityStore.standard().create(entity).map(_ => ())
  }

  private def _require_persisted_logout_account(
    userid: EntityId,
    phase: String
  )(using ExecutionContext): Unit =
    EntityStore.standard().load[UserAccountEntity](userid) match {
      case Consequence.Success(Some(user)) =>
        withClue(s"Logout fixture account identity $phase: ") {
          user.id shouldBe userid
        }
      case Consequence.Success(None) =>
        fail(s"Logout fixture account is missing $phase")
      case failure: Consequence.Failure[_] =>
        fail(s"Logout fixture account restoration failed $phase: ${failure.conclusion}")
    }

  private def _seed_access_session(
    userid: EntityId,
    ownerprincipalid: String,
    token: String
  )(using ExecutionContext): Consequence[EntityId] = {
    val sessionid = ComponentFactory.generateSessionEntityId(AccessSessionQuery.collectionId)
    val principal = ObjectId(Identifier(ownerprincipalid))
    val rights = SecurityAttributes.Rights(
      SecurityAttributes.Rights.Permissions(read = true, write = true, execute = true),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false),
      SecurityAttributes.Rights.Permissions(read = true, write = false, execute = false)
    )
    val tokenhash = java.security.MessageDigest.getInstance("SHA-256")
      .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      .map(b => f"${b & 0xff}%02x").mkString
    val entity = AccessSessionCreateEntity(
      id = Some(sessionid),
      nameAttributes = NameAttributes.simple(Name("logout_access_session")),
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
      refreshSessionId = None,
      tokenHash = UserAccountTokenHash(tokenhash),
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

  private def _stored_access_session(sessionid: EntityId)(using ctx: ExecutionContext): Record = {
    val stored = for {
      cid <- ctx.entityStoreSpace.dataStoreCollection(AccessSessionQuery.collectionId)
      ds <- ctx.dataStoreSpace.dataStore(cid)
      record <- ds.load(cid, DataStore.EntryId(sessionid))
    } yield record
    ComponentFactory.normalizeDataStoreRecord(stored.TAKE.getOrElse(fail("the persisted access session is missing")))
  }

  private def _dummy_action(
    service: String,
    operation: String,
    properties: (String, Any)*
  ): Action =
    DummyAction(_request(service, operation, properties*), operation)

  private final case class RuntimeFixture(core: org.goldenport.cncf.context.ScopeContext.Core)

  private final case class DummyAction(
    request: Request,
    operationname: String
  ) extends Action {
    override def name: String = operationname
    override def createCall(core: ActionCall.Core): ActionCall =
      DummyActionCall(core, this)
  }

  private final case class DummyActionCall(
    core: ActionCall.Core,
    override val action: DummyAction
  ) extends ProcedureActionCall {
    override def execute(): Consequence[OperationResponse] =
      Consequence.success(OperationResponse.void)
  }
}
