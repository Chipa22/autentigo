package org.aulune.authentigo.domain
package token


import user.Email
import user.UserId

import cats.data.NonEmptySet


/** ID token payload.
 *
 *  @param iss Issuer Identifier, should be HTTPS URI of our backend.
 *  @param sub Subject Identifier, should be user's unique ID.
 *  @param aud audiences that this ID Token is intended for.
 *  @param exp expiration time on or after which the ID Token should be
 *    considered invalid.
 *  @param iat time at which the JWT was issued.
 *  @param email user's email.
 *  @note OpenID's ID token was an inspiration, but this token isn't used in
 *    OpenID right now.
 */
final case class IdTokenPayload(
    iss: String,
    sub: UserId,
    aud: NonEmptySet[String],
    exp: Long,
    iat: Long,
    email: Email,
)
