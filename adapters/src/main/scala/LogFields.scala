package org.aulune.authentigo
package adapters


import domain.user.UserId
import tofu.logging.Loggable
import tofu.logging.LoggedValue


/** Log fields for structured logging. */
private[adapters] object LogFields:
  def request[A: Loggable](dto: A): LoggedValue =
    Loggable[A].named("request").loggedValue(dto)

  def userId(id: UserId): LoggedValue =
    Loggable[String].named("user_id").loggedValue(id.toString)
