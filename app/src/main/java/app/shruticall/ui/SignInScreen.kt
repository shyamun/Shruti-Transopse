package app.shruticall.ui

import android.content.Context
import android.content.MutableContextWrapper
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import app.shruticall.BuildConfig
import app.shruticall.R
import app.shruticall.call.ClassServer
import app.shruticall.call.RefusedException
import app.shruticall.data.Account
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

/**
 * Signs in to a class server with Google. It's the first thing someone sees, and it comes back when the
 * server no longer knows them.
 */
@Composable
fun SignInScreen(server: String, first: Boolean, onNotNow: () -> Unit, onSignedIn: (Account) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    if (!first) BackHandler(onBack = onNotNow)
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        AppIcon()
        Text(
            if (first) "Welcome to Shruti Call" else "Sign in",
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            if (first) {
                "Music class online, where you and your teacher each sing in your own shruti."
            } else {
                "You do this once. After that, classes open with one tap."
            },
            Modifier.padding(bottom = 16.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        GoogleButton(if (busy) "Signing in" else "Continue with Google", enabled = !busy) {
            busy = true
            problem = null
            scope.launch {
                try {
                    onSignedIn(signIn(context, server))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("SignIn", "Could not sign in", e)
                    problem = whyNot(e, server)
                }
                busy = false
            }
        }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
        Text(
            "Your class server, $server, gets your name and email address.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (!first) TextButton(onClick = onNotNow) { Text("Not now") }
    }
}

/** Three harmonium keys, the middle one raised. */
@Composable
private fun AppIcon() {
    Box(Modifier.size(96.dp).clip(RoundedCornerShape(28.dp)).background(Color(0xFF0B57D0)), contentAlignment = Alignment.Center) {
        // The drawing has a wide margin, which phones cut off when they show it as an app icon.
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.requiredSize(152.dp))
    }
}

/** Google asks every app to keep to these colours and its own logo. */
@Composable
private fun GoogleButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val dark = isSystemInDarkTheme()
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        shape = CircleShape,
        color = if (dark) Color(0xFF131314) else Color.White,
        contentColor = if (dark) Color(0xFFE3E3E3) else Color(0xFF1F1F1F),
        border = BorderStroke(1.dp, if (dark) Color(0xFF8E918F) else Color(0xFF747775)),
    ) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(painterResource(R.drawable.google_g), contentDescription = null, modifier = Modifier.size(22.dp))
            Text(text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

// ---- behind the button ----

private suspend fun signIn(context: Context, address: String): Account {
    val server = ClassServer(address)
    // Google puts this into the sign-in, and the server checks it. Another server can't pass a sign-in on as its own.
    val salt = UUID.randomUUID().toString()
    val nonce = MessageDigest.getInstance("SHA-256").digest("$address $salt".toByteArray()).joinToString("") { "%02x".format(it) }
    return server.signIn(askGoogle(context, server.googleClientId(), nonce), salt)
}

/** Opens Google's own window. What comes out says who someone is, and is only of use to the owner of [clientId]. */
private suspend fun askGoogle(context: Context, clientId: String, nonce: String): String {
    if (BuildConfig.GOOGLE_STAND_IN.isNotEmpty()) return askStandIn(context, clientId, nonce)
    val option = GetSignInWithGoogleOption.Builder(clientId).setNonce(nonce).build()
    val answer = CredentialManager.create(context).getCredential(
        // The wrapper lets Android let go of this screen if the phone is turned while the window is open.
        MutableContextWrapper(context),
        GetCredentialRequest.Builder().addCredentialOption(option).build(),
    )
    return GoogleIdTokenCredential.createFrom(answer.credential.data).idToken
}

/** In the checks nobody can sign in to a real Google account. See ci/check_app.py. */
private suspend fun askStandIn(context: Context, clientId: String, nonce: String): String = withContext(Dispatchers.IO) {
    val answer = URL("${BuildConfig.GOOGLE_STAND_IN}?app=${context.packageName}&client_id=$clientId&nonce=$nonce").readText()
    answer.ifEmpty { throw GetCredentialCancellationException() }
}

/** What to tell someone who couldn't sign in. Nothing if they closed Google's window themselves. */
private fun whyNot(problem: Exception, server: String): String? {
    val details = problem.message.orEmpty()
    return when {
        problem is RefusedException -> when (problem.why) {
            ClassServer.NOT_A_CLASS_SERVER -> "There is no class server at $server. Check the address."
            "google_unreachable" -> "Your class server couldn't ask Google who you are. Try again in a minute."
            else -> "Your class server didn't accept this sign-in. Try again. (${problem.why})"
        }
        problem is IOException -> "Couldn't reach your class server. Check your internet and try again."
        "[28444]" in details -> "Google doesn't know this app yet. Whoever set up the class server has to add it in Google Cloud."
        problem is GetCredentialCancellationException && "[16]" !in details -> null
        problem is NoCredentialException -> "Add a Google account in your phone's settings, then try again."
        problem is GetCredentialProviderConfigurationException -> "Signing in needs Google Play services, and this phone doesn't have them."
        problem is GetCredentialException -> "Google couldn't sign you in. Try again. ($details)"
        else -> "Couldn't sign in. Try again. ($details)"
    }
}

/** Makes Google ask which account to use the next time. */
suspend fun forgetGoogleChoice(context: Context) {
    try {
        CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
    } catch (e: ClearCredentialException) {
        Log.w("SignIn", "Google still remembers the account", e)
    }
}
