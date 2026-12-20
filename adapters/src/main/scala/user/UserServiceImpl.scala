package org.aulune.authentigo
package adapters
package user


import session.AccessTokenService

import application.user.ConfirmPasswordResetRequest
import application.user.CreateUserRequest
import application.user.RequestPasswordResetRequest
import application.user.UserInfo
import application.user.UserService
import domain.token.TokenString
import domain.token.TotpSecret
import domain.token.VerificationCode
import domain.user.Email
import domain.user.User
import domain.user.UserConstraint
import domain.user.UserId
import domain.user.UserRepository
import domain.user.UserValidationError

import cats.MonadThrow
import cats.data.EitherT
import cats.effect.std.UUIDGen
import cats.syntax.all.given
import org.aulune.commons.errors.ErrorResponse
import tofu.logging.Logging


/** [[UserService]] implementation.
 *  @param repo repository with users.
 *  @param hasher password hasher.
 *  @param accessTokenService service used to decode the caller's access token
 *    for the self-only [[getUser]] check.
 *  @param codeService generates random codes and password change markers.
 *  @param emailSender sends password-reset codes to users.
 *  @tparam F effect type.
 */
final class UserServiceImpl[F[_]: {MonadThrow, UUIDGen, Logging.Make}](
    repo: UserRepository[F],
    hasher: PasswordHasher[F],
    accessTokenService: AccessTokenService[F],
    codeService: VerificationCodeService[F],
    emailSender: EmailSender[F],
) extends UserService[F]:

  private val logger = Logging.Make[F].byName(getClass.getName)

  override def createUser(
      request: CreateUserRequest,
  ): F[Either[ErrorResponse, UserInfo]] = (for
    _ <- EitherT.liftF(
      logger
        .info("User creation requested", LogFields.request(request)),
    )
    _ <- validatePassword(request.password)
    id <- EitherT.right(UUIDGen[F].randomUUID.map(UserId.apply))
    totpSecret <- EitherT.right[ErrorResponse](codeService.generateSecret)
    user <- EitherT.fromEither[F](buildUser(id, totpSecret, request))
    verified <- EitherT.right[ErrorResponse](verify(user.email, true, request.code))
    _ <- EitherT.cond[F](verified, (), UserServiceErrorResponses.InvalidCode)
    hashed <- EitherT.right(hasher.hashPassword(request.password))
    withPassword <- EitherT.fromEither[F](
      user
        .update(hashedPassword = Some(hashed))
        .toEither
        .leftMap(UserServiceErrorResponses.invalidRegistrationDetails),
    )
    persisted <- EitherT(repo.persist(withPassword).map {
      case Right(u)                         => u.asRight[ErrorResponse]
      case Left(UserConstraint.UniqueEmail) =>
        UserServiceErrorResponses.EmailTaken.asLeft
      case Left(UserConstraint.UniqueId) =>
        UserServiceErrorResponses.AlreadyRegistered.asLeft
    })
    _ <- EitherT.liftF(
      logger.info(
        "User created",
        LogFields.userId(persisted.id),
      ),
    )
  yield toUserInfo(persisted)).value.handleErrorWith(handleInternal)

  override def getUser(
      id: String,
      accessToken: String,
  ): F[Either[ErrorResponse, UserInfo]] = (for
    _ <- EitherT.liftF(logger.info("User lookup requested"))
    userId <-
      EitherT.fromOption(UserId(id), UserServiceErrorResponses.InvalidUserId)
    token <- EitherT.fromOption(TokenString(accessToken), Unauthenticated)
    callerId <- EitherT.fromOptionF(
      accessTokenService.decodeAccessToken(token),
      Unauthenticated,
    )
    _ <- EitherT.cond[F](
      callerId == userId,
      (),
      UserServiceErrorResponses.PermissionDenied,
    )
    user <- EitherT.fromOptionF(
      repo.get(userId),
      UserServiceErrorResponses.UserNotFound,
    )
  yield toUserInfo(user)).value.handleErrorWith(handleInternal)

  override def requestPasswordReset(
      request: RequestPasswordResetRequest,
  ): F[Either[ErrorResponse, Unit]] = (for
    _ <- EitherT.liftF(
      logger
        .info("Password reset requested", LogFields.request(request)),
    )
    maybeUser <- EitherT.right[ErrorResponse](Email(request.email) match
      case Some(email) => repo.getByEmail(email)
      case None        => None.pure[F])
    _ <- EitherT.right[ErrorResponse](maybeUser match
      case Some(user) => issueAndSendCode(user.email, false)
      case None       => ().pure[F])
  yield ()).value.handleErrorWith(handleInternal)

  override def confirmPasswordReset(
      request: ConfirmPasswordResetRequest,
  ): F[Either[ErrorResponse, Unit]] = (for
    _ <- EitherT.liftF(
      logger.info(
        "Password reset confirmation requested",
        LogFields.request(request),
      ),
    )
    email <- EitherT.fromOption(
      Email(request.email),
      UserServiceErrorResponses.InvalidPasswordReset,
    )
    user <- EitherT.fromOptionF(
      repo.getByEmail(email),
      UserServiceErrorResponses.InvalidPasswordReset,
    )
    _ <- validatePassword(request.newPassword)
    valid <- EitherT.right[ErrorResponse](verify(email, false, request.code))
    _ <-
      EitherT.cond[F](valid, (), UserServiceErrorResponses.InvalidPasswordReset)
    newHash <-
      EitherT.right[ErrorResponse](hasher.hashPassword(request.newPassword))
    newSecret <- EitherT.right[ErrorResponse](codeService.generateSecret)
    updated <- EitherT.right[ErrorResponse](
      repo.updatePassword(
        user.id,
        newHash,
        newSecret,
        expectedTotpSecret = user.totpSecret,
      ),
    )
    _ <- EitherT.cond[F](
      updated,
      (),
      UserServiceErrorResponses.InvalidPasswordReset,
    )
    _ <- EitherT.liftF(
      logger.info(
        "Password reset completed",
        LogFields.userId(user.id),
      ),
    )
  yield ()).value.handleErrorWith(handleInternal)

  private def validatePassword(value: String): EitherT[F, ErrorResponse, Unit] =
    val size = value.codePointCount(0, value.length)
    EitherT.cond[F](!value.isBlank && size >= 8 && size <= 128, (),
      UserServiceErrorResponses.InvalidPassword)

  override def requestRegistrationCode(
      request: RequestPasswordResetRequest,
  ): F[Either[ErrorResponse, Unit]] = (for
    email <- EitherT.fromOption[F](Email(request.email), UserServiceErrorResponses.InvalidCode)
    existing <- EitherT.right[ErrorResponse](repo.getByEmail(email))
    _ <- EitherT.right[ErrorResponse](existing.fold(issueAndSendCode(email, true))(_ => ().pure[F]))
  yield ()).value.handleErrorWith(handleInternal)

  private def issueAndSendCode(email: Email, signup: Boolean): F[Unit] =
    for
      code <- codeService.generateCode
      digest <- hasher.hashPassword(code)
      issued <- repo.issue(email, signup, digest, codeService.ttlSeconds)
      _ <- if !issued then ().pure[F]
           else
             val send = if signup then
               emailSender.send(email, "Confirm your email", s"Your registration code is: $code.")
             else emailSender.send(email, PasswordResetEmail.Subject, PasswordResetEmail.body(code))
             send.handleErrorWith(e => repo.consume(email, signup, digest) *> e.raiseError[F, Unit])
    yield ()

  private def verify(email: Email, signup: Boolean, raw: String): F[Boolean] =
    VerificationCode(raw) match
      case None => false.pure[F]
      case Some(code) => repo.attemptCode(email, signup).flatMap {
        case None => false.pure[F]
        case Some(digest) => hasher.verifyPassword(code, digest).flatMap {
          case true => repo.consume(email, signup, digest)
          case false => false.pure[F]
        }
      }

  /** Makes [[UserInfo]] out of a domain [[User]]. */
  private def toUserInfo(user: User): UserInfo =
    UserInfo(id = user.id, email = user.email)

  /** Builds a new user from a registration request.
   *  @param id ID to assign to the new user.
   *  @param totpSecret initial password change marker.
   *  @param request registration request.
   */
  private def buildUser(
      id: UserId,
      totpSecret: TotpSecret,
      request: CreateUserRequest,
  ): Either[ErrorResponse, User] = Email(request.email)
    .toValidNec(UserValidationError.InvalidEmail)
    .andThen(email =>
      User.create(id = id, email = email, totpSecret = totpSecret),
    )
    .toEither
    .leftMap(UserServiceErrorResponses.invalidRegistrationDetails)

  /** Logs any error and returns internal error response. */
  private def handleInternal[A](e: Throwable) =
    for _ <- logger.errorCause("Uncaught exception", e)
    yield Internal.asLeft[A]
