package org.aulune.authentigo.application
package user


import tofu.logging.Loggable
import tofu.logging.derivation.MaskMode
import tofu.logging.derivation.derived
import tofu.logging.derivation.masked


/** Request to set a new password using an emailed reset code.
 *  @param email account email.
 *  @param code reset code sent to `email`.
 *  @param newPassword plain-text password to set.
 */
final case class ConfirmPasswordResetRequest(
    @masked(MaskMode.Erase) email: String,
    @masked(MaskMode.Erase) code: String,
    @masked(MaskMode.Erase) newPassword: String,
) derives Loggable
