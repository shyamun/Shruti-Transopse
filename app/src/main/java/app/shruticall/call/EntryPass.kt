package app.shruticall.call

import app.shruticall.BuildConfig
import io.livekit.android.token.DevelopmentTokenServerOptions
import io.livekit.android.token.TokenRequestOptions
import io.livekit.android.token.TokenSource
import io.livekit.android.token.TokenSourceResponse
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** LiveKit answered, but not with a pass. The token server ID is wrong, or its switch is off. */
class UnknownServerException(cause: Throwable) : Exception(cause)

/**
 * Asks LiveKit's development token server to let [identity] into [room].
 *
 * @throws UnknownServerException if LiveKit doesn't know the server ID
 * @throws IOException if LiveKit could not be reached
 */
suspend fun entryPass(server: String, room: String, identity: String): TokenSourceResponse {
    val address = DevelopmentTokenServerOptions(baseUrl = BuildConfig.TOKEN_SERVER.ifEmpty { null })
    val answer = withTimeoutOrNull(20_000) {
        TokenSource.fromDevelopmentTokenServer(server, address)
            .fetch(TokenRequestOptions(roomName = room, participantIdentity = identity))
    } ?: throw IOException("No answer from LiveKit")
    return answer.getOrElse { throw it as? IOException ?: UnknownServerException(it) }
}
