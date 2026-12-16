package org.aulune.authentigo.domain
package token


import user.UserId

import cats.data.NonEmptySet


/** Access token payload.
 *
 *  @param iss Issuer Identifier, should be HTTPS URI of our backend.
 *  @param sub Subject Identifier, should be user's unique ID.
 *  @param aud audiences that this access token is intended for.
 *  @param exp expiration time on or after which the access token should be
 *    considered invalid.
 *  @param iat time at which the JWT was issued.
 */
final case class AccessTokenPayload(
    iss: String,
    sub: UserId,
    aud: NonEmptySet[String],
    exp: Long,
    iat: Long,
)
