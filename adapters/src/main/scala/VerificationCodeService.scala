package org.aulune.authentigo
package adapters


import domain.token.TotpSecret
import domain.token.VerificationCode


trait VerificationCodeService[F[_]]:
  def ttlSeconds: Long
  def generateSecret: F[TotpSecret]
  def generateCode: F[VerificationCode]
