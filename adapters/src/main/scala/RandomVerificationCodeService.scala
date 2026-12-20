package org.aulune.authentigo
package adapters

import domain.token.{TotpSecret, VerificationCode}
import cats.effect.Sync
import scala.concurrent.duration.FiniteDuration

final class RandomVerificationCodeService[F[_]: Sync](expiration: FiniteDuration)
    extends VerificationCodeService[F]:
  private val random = new java.security.SecureRandom()
  val ttlSeconds: Long = expiration.toSeconds
  def generateSecret: F[TotpSecret] = Sync[F].delay {
    val bytes = new Array[Byte](32)
    random.nextBytes(bytes)
    TotpSecret.unsafe(java.util.Base64.getEncoder.encodeToString(bytes))
  }
  def generateCode: F[VerificationCode] = Sync[F].delay {
    VerificationCode.unsafe((1000000 + random.nextInt(1000000)).toString.tail)
  }
