package org.aulune.authentigo
package adapters

import application.session.{CreateSessionRequest, Session}
import application.user.*
import domain.token.*
import domain.user.*
import session.*
import user.{UserServiceImpl, UserServiceErrorResponses as Errors}
import cats.effect.IO
import cats.effect.unsafe.implicits.global
import org.aulune.commons.errors.ErrorStatus
import tofu.logging.Logging

final class AuthServiceSuite extends munit.FunSuite:
  private given Logging.Make[IO] = Logging.Make.plain[IO]
  private val id = UserId.unsafe("00000000-0000-4000-8000-000000000001")
  private val email = Email.unsafe("alice@example.com")
  private val initialSecret = TotpSecret.unsafe("initial")
  private val rotated = TotpSecret.unsafe("rotated")
  private val initial = User.unsafe(id, email, Some("stored"), initialSecret)
  private val login = CreateSessionRequest.BasicAuthentication(email, "correct")
  private val reset = ConfirmPasswordResetRequest(email, "012345", "replacement")
  private val expectedSession = Session("issued-access", "issued-id", "issued-refresh")

  private class Fixture extends UserRepository[IO] with PasswordHasher[IO]
      with VerificationCodeService[IO] with EmailSender[IO]
      with AccessTokenService[IO] with IdTokenService[IO] with RefreshTokenService[IO]:
    var account = Option(initial)
    var messages = List.empty[(Email, String)]
    var tokenRecipients = List.empty[UserId]
    var writes = 0
    var hashes = 0
    var lookups = 0
    val users = new UserServiceImpl[IO](this, this, this, this, this)
    val sessions = new SessionServiceImpl[IO](
      this, new BasicAuthenticationHandlerImpl[IO](this, this), this, this, this,
    )

    def persist(u: User): IO[Either[UserConstraint, User]] = IO {
      if account.exists(_.email == u.email) then Left(UserConstraint.UniqueEmail)
      else
        writes += 1
        account = Some(u)
        Right(u)
    }
    def get(uid: UserId): IO[Option[User]] = IO {
      lookups += 1
      account.filter(_.id == uid)
    }
    def getByEmail(address: Email): IO[Option[User]] = IO {
      lookups += 1
      account.filter(_.email == address)
    }
    def updatePassword(uid: UserId, hash: String, secret: TotpSecret, expected: TotpSecret): IO[Boolean] = IO {
      account match
        case Some(u) if u.id == uid && u.totpSecret == expected =>
          writes += 1
          account = Some(User.unsafe(uid, u.email, Some(hash), secret))
          true
        case _ => false
    }
    def hashPassword(password: String): IO[String] = IO {
      hashes += 1
      if password == "replacement" then "new-hash" else "stored"
    }
    def verifyPassword(password: String, hashed: String): IO[Boolean] =
      IO.pure((password, hashed) == ("correct", "stored") || (password, hashed) == ("replacement", "new-hash"))
    def generateSecret: IO[TotpSecret] = IO.pure(rotated)
    def generateCode(secret: TotpSecret): IO[VerificationCode] = IO.pure(VerificationCode.unsafe("012345"))
    def verifyCode(secret: TotpSecret, code: VerificationCode): IO[Boolean] =
      IO.pure(secret == initialSecret && code == "012345")
    def send(to: Email, subject: String, body: String): IO[Unit] = IO {
      messages = messages :+ (to, body)
    }
    def decodeAccessToken(token: TokenString): IO[Option[UserId]] = IO.pure(Option.when(token == "access")(id))
    def decodeRefreshToken(token: TokenString): IO[Option[UserId]] = IO.pure(Option.when(token == "refresh")(id))
    private def issue(user: User, value: String): IO[TokenString] = IO {
      tokenRecipients = user.id :: tokenRecipients
      TokenString.unsafe(value)
    }
    def generateAccessToken(user: User) = issue(user, expectedSession.accessToken)
    def generateIdToken(user: User) = issue(user, expectedSession.idToken)
    def generateRefreshToken(user: User) = issue(user, expectedSession.refreshToken)

  test("registration persists a hash and returns the new public profile") {
    val f = new Fixture
    f.account = None
    val result = f.users.createUser(CreateUserRequest(email, "correct")).unsafeRunSync()
    val saved = f.account.get
    assertEquals(result, Right(UserInfo(saved.id, email)))
    assertEquals(saved.hashedPassword, Some("stored"))
    assert(saved.totpSecret == rotated)
    assertEquals((f.hashes, f.writes), (1, 1))
  }

  test("invalid email is rejected before hashing or saving") {
    val f = new Fixture
    val result = f.users.createUser(CreateUserRequest("invalid", "correct")).unsafeRunSync()
    assertEquals(result.left.map(_.status), Left(ErrorStatus.InvalidArgument))
    assertEquals((f.hashes, f.writes), (0, 0))
  }

  test("duplicate email returns EmailTaken without replacing the existing user") {
    val f = new Fixture
    assertEquals(f.users.createUser(CreateUserRequest(email, "replacement")).unsafeRunSync(), Left(Errors.EmailTaken))
    assertEquals(f.account, Some(initial))
  }

  test("successful login issues all three tokens for the authenticated account") {
    val f = new Fixture
    assertEquals(f.sessions.createSession(login).unsafeRunSync(), Right(expectedSession))
    assertEquals(f.tokenRecipients, List.fill(3)(id))
  }

  test("unknown user, malformed email and incorrect password yield the same error") {
    val f = new Fixture
    List(("missing@example.com", "correct"), ("invalid", "correct"), (email, "incorrect")).foreach {
      case (address, password) =>
        val input = CreateSessionRequest.BasicAuthentication(address, password)
        assertEquals(f.sessions.createSession(input).unsafeRunSync(), Left(SessionServiceErrorResponses.InvalidCredentials))
    }
    assert(f.tokenRecipients.isEmpty)
  }

  test("accounts with no stored password cannot log in with basic authentication") {
    val f = new Fixture
    f.account = Some(User.unsafe(id, email, None, initialSecret))
    assertEquals(f.sessions.createSession(login).unsafeRunSync(), Left(SessionServiceErrorResponses.InvalidCredentials))
    assert(f.tokenRecipients.isEmpty)
  }

  test("valid refresh resolves the account and renews the complete session") {
    val f = new Fixture
    assertEquals(f.sessions.refreshSession(" refresh ").unsafeRunSync(), Right(expectedSession))
    assertEquals(f.tokenRecipients, List.fill(3)(id))
  }

  test("blank, invalid or orphaned refresh tokens never issue a session") {
    val f = new Fixture
    for token <- List(" ", "access", "invalid") do
      assertEquals(f.sessions.refreshSession(token).unsafeRunSync(), Left(Unauthenticated))
    assertEquals(f.lookups, 0)
    f.account = None
    assertEquals(f.sessions.refreshSession("refresh").unsafeRunSync(), Left(Unauthenticated))
    assert(f.tokenRecipients.isEmpty)
  }

  test("profile lookup rejects other users and invalid tokens before storage access") {
    val f = new Fixture
    val other = "00000000-0000-4000-8000-000000000002"
    assertEquals(f.users.getUser(other, "access").unsafeRunSync(), Left(Errors.PermissionDenied))
    assertEquals(f.users.getUser(id.toString, "invalid").unsafeRunSync(), Left(Unauthenticated))
    assertEquals(f.users.getUser("bad-id", "access").unsafeRunSync(), Left(Errors.InvalidUserId))
    assertEquals(f.lookups, 0)
    assertEquals(f.users.getUser(id.toString, "access").unsafeRunSync(), Right(UserInfo(id, email)))
  }

  test("password reset responds uniformly but only mails a registered address") {
    val f = new Fixture
    for address <- List("unknown@example.com", "bad", email) do
      assertEquals(f.users.requestPasswordReset(RequestPasswordResetRequest(address)).unsafeRunSync(), Right(()))
    assertEquals(f.messages.map(_._1), List(email))
    assert(f.messages.head._2.contains("012345"))
  }

  test("invalid reset codes do not hash or write a password") {
    val f = new Fixture
    for code <- List("12345", "1234567", "12a456", "999999") do
      assertEquals(f.users.confirmPasswordReset(reset.copy(code = code)).unsafeRunSync(), Left(Errors.InvalidPasswordReset))
    assertEquals((f.hashes, f.writes), (0, 0))
  }

  test("successful reset rotates the secret, invalidates the old password and prevents replay") {
    val f = new Fixture
    assertEquals(f.users.confirmPasswordReset(reset).unsafeRunSync(), Right(()))
    assertEquals(f.account.flatMap(_.hashedPassword), Some("new-hash"))
    assert(f.account.exists(_.totpSecret == rotated))
    assertEquals(f.users.confirmPasswordReset(reset).unsafeRunSync(), Left(Errors.InvalidPasswordReset))
    assertEquals(f.writes, 1)
    assertEquals(f.sessions.createSession(login).unsafeRunSync(), Left(SessionServiceErrorResponses.InvalidCredentials))
    val updated = CreateSessionRequest.BasicAuthentication(email, "replacement")
    assertEquals(f.sessions.createSession(updated).unsafeRunSync(), Right(expectedSession))
  }

  test("a concurrent change that prevents the password update is reported as a failed reset") {
    val f = new Fixture:
      override def updatePassword(uid: UserId, hash: String, secret: TotpSecret, expected: TotpSecret) = IO.pure(false)
    assertEquals(f.users.confirmPasswordReset(reset).unsafeRunSync(), Left(Errors.InvalidPasswordReset))
    assertEquals(f.account, Some(initial))
  }
