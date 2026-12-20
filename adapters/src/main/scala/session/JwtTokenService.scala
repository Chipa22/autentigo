package org.aulune.authentigo
package adapters
package session


import domain.token.AccessTokenPayload
import domain.token.IdTokenPayload
import domain.token.RefreshTokenPayload
import domain.token.TokenString
import domain.user.Email
import domain.user.User
import domain.user.UserId
import cats.Monad
import cats.data.NonEmptySet
import cats.data.OptionT
import cats.effect.Clock
import cats.effect.Sync
import cats.syntax.all.given
import com.nimbusds.jose.jwk.JWK
import io.circe.parser.decode
import io.circe.syntax.given
import io.circe.Decoder
import io.circe.Encoder
import tofu.logging.Logging
import pdi.jwt.JwtAlgorithm
import pdi.jwt.JwtCirce
import pdi.jwt.JwtClaim
import pdi.jwt.JwtHeader
import pdi.jwt.JwtOptions

import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.time.Instant
import scala.concurrent.duration.FiniteDuration


/** Implementation of [[AccessTokenService]], [[IdTokenService]] and
 *  [[RefreshTokenService]].
 *  @param issuer what to put in `iss`.
 *  @param privateKey EC private key used to sign tokens.
 *  @param publicKey EC public key used to verify tokens (the counterpart of
 *    `privateKey`).
 *  @param accessExpiration expiration time for access and ID tokens.
 *  @param refreshExpiration expiration time for refresh tokens.
 *  @tparam F effect type.
 */
final class JwtTokenService[F[_]: {Monad, Clock, Logging.Make}](
    issuer: String,
    accessAudiences: NonEmptySet[String],
    idAudiences: NonEmptySet[String],
    privateKey: ECPrivateKey,
    publicKey: ECPublicKey,
    accessExpiration: FiniteDuration,
    refreshExpiration: FiniteDuration,
) extends AccessTokenService[F]
    with IdTokenService[F]
    with RefreshTokenService[F]:

  import JwtTokenService.TokenType

  private val logger = Logging.Make[F].byName(getClass.getName)

  // Expiration checks are disable to do them manually
  private val options = JwtOptions(expiration = false)
  private val algo = JwtAlgorithm.ES256

  override def generateAccessToken(user: User): F[TokenString] =
    Clock[F].realTimeInstant.map { now =>
      val payload = makeAccessTokenPayload(user, now, maxAccessExp)
      sign(payload, TokenType.Access)
    }

  /** Makes [[AccessTokenPayload]] for given values. */
  private def makeAccessTokenPayload(
      user: User,
      now: Instant,
      maxExp: Long,
  ): AccessTokenPayload =
    val iat = now.getEpochSecond
    val exp = iat + maxExp
    AccessTokenPayload(
      iss = issuer,
      sub = user.id,
      aud = accessAudiences,
      exp = exp,
      iat = iat,
    )

  override def generateIdToken(user: User): F[TokenString] =
    Clock[F].realTimeInstant.map { now =>
      val payload = makeIdTokenPayload(user, now)
      sign(payload, TokenType.Id)
    }

  /** Makes [[IdTokenPayload]] for given values. */
  private def makeIdTokenPayload(user: User, now: Instant): IdTokenPayload =
    val iat = now.getEpochSecond
    val exp = iat + maxAccessExp
    IdTokenPayload(
      iss = issuer,
      sub = user.id,
      aud = idAudiences,
      exp = exp,
      iat = iat,
      email = user.email,
    )

  override def generateRefreshToken(user: User): F[TokenString] =
    Clock[F].realTimeInstant.map { now =>
      val payload = makeRefreshTokenPayload(user, now)
      sign(payload, TokenType.Refresh)
    }

  /** Makes [[RefreshTokenPayload]] for given values. */
  private def makeRefreshTokenPayload(
      user: User,
      now: Instant,
  ): RefreshTokenPayload =
    val iat = now.getEpochSecond
    val exp = iat + maxRefreshExp
    RefreshTokenPayload(version = user.sessionVersion, iss = issuer, sub = user.id, exp = exp, iat = iat)

  private def sign[A: Encoder](payload: A, tokenType: TokenType): TokenString =
    val header = JwtHeader(algo, tokenType.headerValue)
    TokenString.unsafe(
      JwtCirce.encode(header.toJson, payload.asJson.noSpaces, privateKey, algo),
    )

  override def decodeAccessToken(
      token: TokenString,
  ): F[Option[UserId]] = decodeSubject[AccessTokenPayload, UserId](
    token = token,
    expectedType = TokenType.Access,
    maxExp = maxAccessExp,
    getIss = _.iss,
    getIat = _.iat,
    getExp = _.exp,
    getSub = _.sub,
  )

  override def decodeRefreshToken(
      token: TokenString,
  ): F[Option[(UserId, Long)]] = decodeSubject[RefreshTokenPayload, (UserId, Long)](
    token = token,
    expectedType = TokenType.Refresh,
    maxExp = maxRefreshExp,
    getIss = _.iss,
    getIat = _.iat,
    getExp = _.exp,
    getSub = p => (p.sub, p.version),
  )

  /** Decodes given token's subject, checking its expiration against `maxExp`.
   *  @param token token to decode.
   *  @param maxExp maximum allowed time-to-live for this kind of token.
   *  @param getExp extracts `exp` claim from payload.
   *  @param getSub extracts `sub` claim from payload.
   */
  private def decodeSubject[Payload: Decoder, A](
      token: TokenString,
      expectedType: TokenType,
      maxExp: Long,
      getIss: Payload => String,
      getIat: Payload => Long,
      getExp: Payload => Long,
      getSub: Payload => A,
  ): F[Option[A]] = (for
    _ <- OptionT.liftF(logger.debug("Decoding token"))
    claim <- decodeClaim(token, expectedType).toOptionT
    payload <- decode[Payload](claim.toJson).toOption.toOptionT
    valid <- OptionT.liftF(
      validateToken(
        issuer = getIss(payload),
        issuedAt = getIat(payload),
        expiration = getExp(payload),
        maxExp = maxExp,
      ),
    )
    id <- OptionT.when(valid)(getSub(payload))
  yield id).value

  /** Returns claim if token is successfully decoded.
   *  @param token token.
   */
  private def decodeClaim(
      token: TokenString,
      expectedType: TokenType,
  ): Option[JwtClaim] = JwtCirce
    .decodeAll(token, publicKey, Seq(algo), options)
    .toOption
    .collect {
      case (header, claim, _)
           if header.typ.contains(expectedType.headerValue) => claim
    }

  /** Validates the issuer and original lifetime claims against configuration
   *  and current time.
   *
   *  A token is considered valid if:
   *    - its expiration timestamp is after the current time (i.e. not expired),
   *      and
   *    - its expiration timestamp is not too far in the future, based on given
   *      `maxExp`.
   *
   *  @param issuer token `iss` claim.
   *  @param issuedAt token `iat` claim.
   *  @param expiration token `exp` claim.
   *  @param maxExp maximum allowed time-to-live for this kind of token.
   *  @return `true` if the token is valid, `false` otherwise.
   */
  private def validateToken(
      issuer: String,
      issuedAt: Long,
      expiration: Long,
      maxExp: Long,
  ): F[Boolean] = Clock[F].realTimeInstant.map { now =>
    issuer == this.issuer &&
    issuedAt <= now.getEpochSecond &&
    expiration > issuedAt &&
    BigInt(expiration) - BigInt(issuedAt) <= BigInt(maxExp) &&
    now.getEpochSecond < expiration &&
    expiration <= maxAllowed(now, maxExp)
  }

  private val maxAccessExp = accessExpiration.toSeconds
  private val maxRefreshExp = refreshExpiration.toSeconds

  /** Maximum allowed instant of time for a token's `exp` field.
   *  @param now current timestamp.
   *  @param maxExp maximum allowed time-to-live for this kind of token.
   */
  private def maxAllowed(now: Instant, maxExp: Long) =
    now.plusSeconds(maxExp).getEpochSecond

  private given Encoder[AccessTokenPayload] = Encoder.derived
  private given Decoder[AccessTokenPayload] = Decoder.derived
  private given Encoder[IdTokenPayload] = Encoder.derived
  private given Encoder[RefreshTokenPayload] = Encoder.derived
  private given Decoder[RefreshTokenPayload] = Decoder.derived

  private given Decoder[NonEmptySet[String]] = Decoder.instance { cursor =>
    val audiences = cursor.value.asString match
      case Some(audience) => Right(List(audience))
      case None           => cursor.as[List[String]]

    audiences.flatMap { values =>
      NonEmptySet
        .fromSet(scala.collection.immutable.SortedSet.from(values))
        .toRight(
          io.circe.DecodingFailure("aud must not be empty", cursor.history),
        )
    }
  }
  private given Decoder[UserId] = Decoder.decodeUUID.map(UserId.apply)
  private given Encoder[UserId] = Encoder.encodeUUID.contramap(identity)
  private given Encoder[Email] = Encoder.encodeString.contramap(identity)


object JwtTokenService:
  /** Allowed token types.
   *  @param headerValue value to put into `typ` header.
   */
  private enum TokenType(val headerValue: String):
    case Access extends TokenType("at+jwt")
    case Refresh extends TokenType("autentigo-refresh+jwt")
    case Id extends TokenType("id_token+jwt")

  /** Builds an instance from PEM-encoded EC keys.
   *  @param issuer what to put in `iss`.
   *  @param privateKeyPem PEM-encoded EC private key (PKCS8).
   *  @param publicKeyPem PEM-encoded EC public key (SPKI).
   *  @param accessExpiration expiration time for access and ID tokens.
   *  @param refreshExpiration expiration time for refresh tokens.
   *  @tparam F effect type.
   *  @throws IllegalArgumentException if either PEM can't be parsed as an EC
   *    key.
   */
  def build[F[_]: {Sync, Clock, Logging.Make}](
      issuer: String,
      accessAudiences: NonEmptySet[String],
      idAudiences: NonEmptySet[String],
      privateKeyPem: PemKey,
      publicKeyPem: PemKey,
      accessExpiration: FiniteDuration,
      refreshExpiration: FiniteDuration,
  ): F[JwtTokenService[F]] = Sync[F].delay {
    val keyPair = JWK
      .parseFromPEMEncodedObjects(
        privateKeyPem + "\n" + publicKeyPem,
      )
      .toECKey
    val privateKey = keyPair.toECPrivateKey
    val publicKey = keyPair.toECPublicKey
    new JwtTokenService[F](
      issuer = issuer,
      accessAudiences = accessAudiences,
      idAudiences = idAudiences,
      privateKey = privateKey,
      publicKey = publicKey,
      accessExpiration = accessExpiration,
      refreshExpiration = refreshExpiration,
    )
  }
