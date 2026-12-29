package app.shruticall.call

import android.content.Context
import app.shruticall.BuildConfig
import app.shruticall.data.Accounts
import app.shruticall.data.ClassLink
import io.livekit.android.token.DevelopmentTokenServerOptions
import io.livekit.android.token.TokenRequestOptions
import io.livekit.android.token.TokenSource
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** Lets one phone into one class: where LiveKit is, and what to show it. */
class Pass(val url: String, val token: String)

/** LiveKit answered, but not with a pass. The token server ID is wrong, or its switch is off. */
class UnknownServerException(cause: Throwable) : Exception(cause)

/**
 * Asks for [identity] to be let into [room].
 *
 * @throws UnknownServerException if LiveKit Cloud doesn't know the server ID
 * @throws RefusedException if a class server of someone's own says no
 * @throws IOException if there is no answer
 */
suspend fun entryPass(context: Context, server: String, room: String, identity: String): Pass {
    if (!ClassLink.isAddress(server)) return cloudPass(server, room, identity)
    val accounts = Accounts.of(context)
    val account = accounts.at(server) ?: throw RefusedException(ClassServer.SIGNED_OUT)
    return accounts.ask(account) { pass(room, identity) }
}

/** From LiveKit Cloud's development token server, which lets in anyone who knows its ID. */
suspend fun cloudPass(serverId: String, room: String, identity: String): Pass {
    val address = DevelopmentTokenServerOptions(baseUrl = BuildConfig.TOKEN_SERVER.ifEmpty { null })
    val answer = withTimeoutOrNull(20_000) {
        TokenSource.fromDevelopmentTokenServer(serverId, address)
            .fetch(TokenRequestOptions(roomName = room, participantIdentity = identity))
    } ?: throw IOException("No answer from LiveKit")
    val pass = answer.getOrElse { throw it as? IOException ?: UnknownServerException(it) }
    return Pass(pass.serverUrl, pass.participantToken)
}
