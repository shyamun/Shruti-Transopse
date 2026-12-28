package app.shruticall.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.shruticall.call.CallManager
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.track.VideoTrack
import livekit.org.webrtc.RendererCommon

/** Shows one camera, filling the space it is given. */
@Composable
fun VideoView(track: VideoTrack, mirror: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    key(track) {
        val view = remember {
            TextureViewRenderer(context).apply {
                CallManager.prepareVideoView(this)
                setMirror(mirror)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            }
        }
        DisposableEffect(Unit) {
            track.addRenderer(view)
            onDispose {
                track.removeRenderer(view)
                view.release()
            }
        }
        AndroidView(factory = { view }, modifier = modifier)
    }
}
