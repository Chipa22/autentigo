package org.aulune.authentigo
package adapters
package user


import UserMetas.given
import domain.token.TotpSecret
import domain.user.Email
import domain.user.User
import domain.user.UserConstraint
import domain.user.UserId
import domain.user.UserRepository

import cats.effect.MonadCancelThrow
import cats.syntax.all.given
import doobie.Meta
import doobie.Transactor
import doobie.implicits.toSqlInterpolator
import doobie.postgres.implicits.UuidType
import doobie.syntax.all.given
import org.postgresql.util.PSQLException

import java.util.UUID


/** [[UserRepository]] implementation via PostgreSQL. */
object PostgresUserRepository:
  /** Builds an instance.
   *  @param transactor [[Transactor]] instance.
   *  @tparam F effect type.
   */
  def build[F[_]: MonadCancelThrow](
      transactor: Transactor[F],
  ): F[UserRepository[F]] = new PostgresUserRepository[F](transactor).pure[F]

  private val constraintMap = Map(
    "users_unique_id" -> UserConstraint.UniqueId,
    "users_unique_email" -> UserConstraint.UniqueEmail,
  )

  /** If `e` is a unique-violation error for one of `constraintMap`'s
   *  constraints, returns the violated [[UserConstraint]].
   *  @param e error to inspect.
   */
  private def violatedConstraint(e: Throwable): Option[UserConstraint] = e match
    case e: PSQLException => Option(e.getServerErrorMessage)
        .flatMap(m => Option(m.getConstraint))
        .flatMap(constraintMap.get)
    case _ => None

end PostgresUserRepository


private final class PostgresUserRepository[F[_]: MonadCancelThrow](
    transactor: Transactor[F],
) extends UserRepository[F]:

  private given Meta[UserId] = Meta[UUID].imap(UserId.apply)(identity)

  override def persist(user: User): F[Either[UserConstraint, User]] = sql"""
      |INSERT INTO autentigo.users (id, email, password, totp_secret)
      |VALUES (
      |  ${user.id},
      |  ${user.email},
      |  ${user.hashedPassword},
      |  ${user.totpSecret}
      |)""".stripMargin.update.run
    .as(user)
    .transact(transactor)
    .attempt
    .flatMap {
      case Right(u) => u.asRight[UserConstraint].pure[F]
      case Left(e)  => PostgresUserRepository.violatedConstraint(e) match
          case Some(c) => c.asLeft[User].pure[F]
          case None    => e.raiseError
    }

  override def get(id: UserId): F[Option[User]] = sql"""
      |SELECT id, email, password, totp_secret, session_version
      |FROM autentigo.users
      |WHERE id = $id""".stripMargin
    .query[SelectResult]
    .map(toUser)
    .option
    .transact(transactor)

  override def getByEmail(email: Email): F[Option[User]] = sql"""
    |SELECT id, email, password, totp_secret, session_version
    |FROM autentigo.users
    |WHERE email = $email""".stripMargin
    .query[SelectResult]
    .map(toUser)
    .option
    .transact(transactor)

  override def updatePassword(
      id: UserId,
      newHashedPassword: String,
      newTotpSecret: TotpSecret,
      expectedTotpSecret: TotpSecret,
  ): F[Boolean] = sql"""
      |UPDATE autentigo.users
      |SET session_version = session_version + 1, password = $newHashedPassword, totp_secret = $newTotpSecret
      |WHERE id = $id AND totp_secret = $expectedTotpSecret
      |""".stripMargin.update.run
    .transact(transactor)
    .map(_ > 0)

  private type SelectResult = (
      UserId,
      Email,
      Option[String],
      TotpSecret,
      Long,
  )

  /** Makes users from given data. */
  private def toUser(
      id: UserId,
      email: Email,
      password: Option[String],
      totpSecret: TotpSecret,
      sessionVersion: Long,
  ) = User.unsafe(
    id = id,
    email = email,
    hashedPassword = password,
    totpSecret = totpSecret,
    sessionVersion = sessionVersion,
  )

  override def issue(email: Email, signup: Boolean, digest: String, ttl: Long): F[Boolean] =
    (sql"DELETE FROM autentigo.email_codes WHERE expires <= now()".update.run *>
      sql"""INSERT INTO autentigo.email_codes(email,registration,digest,expires)
            VALUES ($email,$signup,$digest,now()+$ttl * interval '1 second')
            ON CONFLICT(email,registration) DO UPDATE SET
            digest=excluded.digest, issued=now(), expires=excluded.expires, attempts=0
            WHERE email_codes.issued <= now()-interval '60 seconds'""".update.run)
      .transact(transactor).map(_ == 1)

  override def attemptCode(email: Email, signup: Boolean): F[Option[String]] =
    sql"""UPDATE autentigo.email_codes SET attempts=attempts+1
          WHERE email=$email AND registration=$signup AND attempts<5 AND expires>now()
          RETURNING digest""".query[String].option.transact(transactor)

  override def consume(email: Email, signup: Boolean, digest: String): F[Boolean] =
    sql"""DELETE FROM autentigo.email_codes WHERE email=$email AND registration=$signup
          AND digest=$digest AND expires>now()""".update.run.transact(transactor).map(_ == 1)
