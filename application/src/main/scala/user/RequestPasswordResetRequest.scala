package org.aulune.authentigo.application
package user


import tofu.logging.Loggable
import tofu.logging.derivation.MaskMode
import tofu.logging.derivation.derived
import tofu.logging.derivation.masked


/** Request to email a password reset code to the given address.
 *  @param email address to send the reset code to.
 */
final case class RequestPasswordResetRequest(
    @masked(MaskMode.Erase) email: String,
) derives Loggable
