package org.aulune.authentigo
package adapters
package session


import application.session.CreateSessionRequest.BasicAuthentication
import application.session.CreateSessionRequest
import application.session.Session
import application.session.SessionService
import domain.token.TokenString
import domain.user.Email
import domain.user.User
import domain.user.UserRepository

import cats.MonadThrow
import cats.data.EitherT
import cats.syntax.all.given
import org.aulune.commons.errors.ErrorResponse
import tofu.logging.Logging


/** [[SessionService]] implementation.
 *  @param repo repository with users, used to look up the user a refresh token
 *    belongs to.
 *  @param basicAuthHandler service to which basic authentication requests will
 *    be delegated.
 *  @param accessTokenService service that generates access tokens.
 *  @param idTokenService service that generates ID tokens.
 *  @param refreshTokenService service that generates and decodes refresh
 *    tokens.
 *  @tparam F effect type.
 */
final class SessionServiceImpl[F[_]: {MonadThrow, Logging.Make}](
    repo: UserRepository[F],
    basicAuthHandler: BasicAuthenticationHandler[F],
    accessTokenService: AccessTokenService[F],
    idTokenService: IdTokenService[F],
    refreshTokenService: RefreshTokenService[F],
) extends SessionService[F]:

  private val logger = Logging.Make[F].byName(getClass.getName)

  override def createSession(
      request: CreateSessionRequest,
  ): F[Either[ErrorResponse, Session]] = (for
    _ <- EitherT.liftF(
      logger.info(
        "Session creation requested",
        LogFields.request(request),
      ),
    )
    user <- delegateLogin(request)
    _ <- EitherT.liftF(
      logger
        .info("Login succeeded", LogFields.userId(user.id)),
    )
    session <- EitherT.right(makeSessionForUser(user))
  yield session).value.handleErrorWith(handleInternal)

  override def refreshSession(
      refreshToken: String,
  ): F[Either[ErrorResponse, Session]] = (for
    token <- EitherT.fromOption(TokenString(refreshToken), Unauthenticated)
    identityVersion <- EitherT.fromOptionF(
      refreshTokenService.decodeRefreshToken(token),
      Unauthenticated,
    )
    user <- EitherT.fromOptionF(repo.get(identityVersion._1), Unauthenticated)
    _ <- EitherT.cond[F](user.sessionVersion == identityVersion._2, (), Unauthenticated)
    session <- EitherT.right(makeSessionForUser(user))
  yield session).value.handleErrorWith(handleInternal)

  /** Makes [[Session]] tokens for given user.
   *  @param user user for whom session is being made.
   */
  private def makeSessionForUser(user: User): F[Session] =
    for
      accessToken <- accessTokenService.generateAccessToken(user)
      idToken <- idTokenService.generateIdToken(user)
      refreshToken <- refreshTokenService.generateRefreshToken(user)
      _ <- logger.info(
        "Session created",
        LogFields.userId(user.id),
      )
    yield Session(
      accessToken = accessToken,
      idToken = idToken,
      refreshToken = refreshToken,
    )

  /** Delegates login request to a service that can manage it.
   *  @param request login request.
   *  @return user if login is successful, otherwise `None`.
   */
  private def delegateLogin(
      request: CreateSessionRequest,
  ): EitherT[F, ErrorResponse, User] = request match
    case BasicAuthentication(email, password) =>
      for
        email <- EitherT
          .fromOption(
            Email(email),
            SessionServiceErrorResponses.InvalidCredentials,
          )
          .leftSemiflatTap(_ =>
            logger.warn("Login rejected for invalid email format"),
          )
        user <- EitherT
          .fromOptionF(
            basicAuthHandler.authenticate(email, password),
            SessionServiceErrorResponses.InvalidCredentials,
          )
          .leftSemiflatTap(_ => logger.warn("Basic authentication failed"))
      yield user

  /** Logs any error and returns internal error response. */
  private def handleInternal[A](e: Throwable) =
    for _ <- logger.errorCause("Uncaught exception", e)
    yield Internal.asLeft[A]
