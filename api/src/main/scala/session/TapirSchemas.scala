package org.aulune.authentigo
package api
package session


import org.aulune.authentigo.application.session.CreateSessionRequest
import org.aulune.authentigo.application.session.CreateSessionRequest.BasicAuthentication
import org.aulune.authentigo.application.session.Session
import sttp.tapir.FieldName
import sttp.tapir.Schema
import sttp.tapir.SchemaType.SProduct
import sttp.tapir.SchemaType.SProductField
import sttp.tapir.generic.Configuration


private[session] object TapirSchemas:
  private given Configuration = tapirConfig

  private val basicAuthenticationSchema: Schema[BasicAuthentication] =
    Schema.derived

  given Schema[CreateSessionRequest] = Schema(
    schemaType = SProduct(
      List(
        SProductField[CreateSessionRequest, BasicAuthentication](
          FieldName(
            CirceCodecs.configuration.transformConstructorNames(
              classOf[BasicAuthentication].getSimpleName,
            ),
          ),
          basicAuthenticationSchema,
          { case basic: BasicAuthentication => Some(basic) },
        ),
      ),
    ),
    name = Some(Schema.SName(classOf[CreateSessionRequest].getName)),
  )

  given Schema[Session] = Schema.derived
