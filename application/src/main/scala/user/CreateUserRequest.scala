package org.aulune.authentigo.application
package user


import tofu.logging.Loggable
import tofu.logging.derivation.MaskMode
import tofu.logging.derivation.derived
import tofu.logging.derivation.masked


/** Request to register a new user.
 *  @param email desired email.
 *  @param password plain-text password.
 */
final case class CreateUserRequest(
    @masked(MaskMode.Erase) email: String,
    @masked(MaskMode.Erase) code: String,
    @masked(MaskMode.Erase) password: String,
) derives Loggable
