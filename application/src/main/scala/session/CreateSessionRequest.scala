package org.aulune.authentigo.application
package session


import tofu.logging.Loggable
import tofu.logging.derivation.MaskMode
import tofu.logging.derivation.derived
import tofu.logging.derivation.masked


/** Request to create a new session (log in). */
enum CreateSessionRequest derives Loggable:
  /** Authentication via email and password.
   *  @param email email of user trying to log in.
   *  @param password user's password.
   */
  case BasicAuthentication(
      @masked(MaskMode.Erase) email: String,
      @masked(MaskMode.Erase) password: String,
  )
