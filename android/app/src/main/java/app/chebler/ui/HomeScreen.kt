package app.chebler.ui

import android.app.Activity
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.annotation.RawRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.chebler.R
import app.chebler.data.MIN_PASSWORD
import app.chebler.data.emailError
import app.chebler.data.newPasswordError
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the home screen needs from the app; kept small so the screen can be tested on its own. */
data class HomeActions(
    val googleAvailable: Boolean,
    val onGoogle: () -> Unit,
    val onSignIn: (email: String, password: String) -> Unit,
    val onCreate: (email: String, password: String) -> Unit,
    val onReset: suspend (email: String) -> Boolean,
)

/** Colours for content laid over the dark slate video. */
private object Over {
    val Text = Color.White
    val Muted = Color(0xFFC9CFDD)
    val Line = Color.White.copy(alpha = 0.38f)
    val Glass = Color(0xB31A2033)
    val GlassEdge = Color.White.copy(alpha = 0.16f)
    val Night = Color(0xFF1A2033)
    val Error = Color(0xFFF0A3B0)
}

@Composable
fun HomeScreen(app: AppViewModel, s: AppState, host: ComponentActivity) {
    // Light status and navigation icons while the dark video is behind them.
    val view = LocalView.current
    DisposableEffect(Unit) {
        val controller = WindowCompat.getInsetsController((view.context as Activity).window, view)
        val status = controller.isAppearanceLightStatusBars
        val nav = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        onDispose {
            controller.isAppearanceLightStatusBars = status
            controller.isAppearanceLightNavigationBars = nav
        }
    }
    // On a cold start the system splash restores the theme's dark icons when it closes; set them again after it.
    LaunchedEffect(Unit) {
        val controller = WindowCompat.getInsetsController((view.context as Activity).window, view)
        repeat(4) {
            delay(250)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
    }
    HomeContent(
        cluster = app.graph.config.cluster,
        busy = s.busy,
        error = s.message,
        actions = HomeActions(
            googleAvailable = app.graph.google.configured,
            onGoogle = { app.signInWithGoogle(host) },
            onSignIn = app::signInWithEmail,
            onCreate = app::createAccount,
            onReset = app::sendPasswordReset,
        ),
        background = { playing -> OrbitBackground(R.raw.cb_home_orbit, playing) },
    )
}

/**
 * Signed-out home. The orbit video covers the whole screen, behind the system bars;
 * the title rests above the animated objects and the sign-in card below them.
 */
@Composable
fun HomeContent(cluster: String, busy: Boolean, error: String?, actions: HomeActions, background: @Composable (playing: Boolean) -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    var playing by rememberSaveable { mutableStateOf(!reduceMotion) }
    Box(Modifier.fillMaxSize().background(Over.Night)) {
        background(playing)
        // Scrims keep text readable without hiding the objects in the middle.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Over.Night.copy(alpha = 0.78f), 0.22f to Color.Transparent, 0.55f to Color.Transparent, 1f to Over.Night.copy(alpha = 0.85f))))

        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                verticalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.padding(horizontal = Gutter)) {
                    TopRow(cluster, playing) { playing = !playing }
                    Text("Escrow for work on Solana", style = CbType.small.copy(fontWeight = FontWeight.Medium), color = Over.Muted,
                        modifier = Modifier.padding(top = 18.dp))
                    Text("Agree the terms, lock the funds, get paid on approval.", style = CbType.display, color = Over.Text,
                        modifier = Modifier.padding(top = 4.dp).semantics { heading() })
                }
                // Room for the orbiting objects, which sit in the upper middle of the video.
                Spacer(Modifier.height(220.dp))
                AuthCard(busy, error, actions)
            }
        }
    }
}

@Composable
private fun TopRow(cluster: String, playing: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.cb_brand), contentDescription = null, tint = Over.Text, modifier = Modifier.size(24.dp))
        Text(" Chebler", style = CbType.title.copy(fontWeight = FontWeight.Bold), color = Over.Text)
        Spacer(Modifier.weight(1f))
        Text("${cluster.replaceFirstChar { it.uppercase() }} · test assets", style = CbType.small, color = Over.Text,
            modifier = Modifier.border(1.dp, Over.Line, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
        val label = if (playing) "Pause background animation" else "Play background animation"
        Box(Modifier.padding(start = 6.dp).size(48.dp).clip(CircleShape).clickable(onClickLabel = label, onClick = onToggle)
            .semantics(mergeDescendants = true) { contentDescription = label; stateDescription = if (playing) "Playing" else "Paused" },
            contentAlignment = Alignment.Center) {
            Text(if (playing) "❚❚" else "▶", style = CbType.small.copy(fontWeight = FontWeight.Bold), color = Over.Text,
                modifier = Modifier.semantics { invisibleToUser() })
        }
    }
}

private enum class Mode { SignIn, Create }

@Composable
private fun AuthCard(busy: Boolean, error: String?, actions: HomeActions) {
    val scope = rememberCoroutineScope()
    var emailOpen by rememberSaveable { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(Mode.SignIn) }
    var email by rememberSaveable { mutableStateOf("") }
    // Not saveable: a password is never written to the saved-instance bundle.
    var password by remember { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var resetSent by rememberSaveable { mutableStateOf(false) }

    val emailErr = if (tried) emailError(email) else null
    val passwordErr = if (!tried) null else if (mode == Mode.Create) newPasswordError(password) else if (password.isEmpty()) "Enter your password." else null

    fun submit() {
        tried = true
        resetSent = false
        if (emailError(email) != null) return
        if (mode == Mode.Create && newPasswordError(password) != null) return
        if (mode == Mode.SignIn && password.isEmpty()) return
        if (mode == Mode.SignIn) actions.onSignIn(email, password) else actions.onCreate(email, password)
    }

    val shape = RoundedCornerShape(28.dp)
    Column(Modifier.fillMaxWidth().padding(12.dp)
        .background(Over.Glass, shape).border(1.dp, Over.GlassEdge, shape)
        .padding(18.dp)) {
        Text("Sign in to continue", style = CbType.title, color = Over.Text, modifier = Modifier.semantics { heading() })
        if (actions.googleAvailable) LightButton("Continue with Google", enabled = !busy, busy = busy && !emailOpen, onClick = actions.onGoogle)
        if (!emailOpen) {
            GhostButton("Continue with email", enabled = !busy) { emailOpen = true }
        } else {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                Mode.entries.forEachIndexed { i, m ->
                    SegmentedButton(selected = mode == m, onClick = { mode = m; tried = false; resetSent = false },
                        shape = SegmentedButtonDefaults.itemShape(i, Mode.entries.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = Color.White.copy(alpha = 0.18f), activeContentColor = Over.Text, activeBorderColor = Over.Line,
                            inactiveContainerColor = Color.Transparent, inactiveContentColor = Over.Muted, inactiveBorderColor = Over.Line)) {
                        Text(if (m == Mode.SignIn) "Sign in" else "Create account")
                    }
                }
            }
            OutlinedTextField(email, { email = it.take(254) }, label = { Text("Email") }, singleLine = true, isError = emailErr != null,
                supportingText = emailErr?.let { { Text(it) } }, colors = fieldColors(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            OutlinedTextField(password, { password = it.take(128) }, label = { Text("Password") }, singleLine = true, isError = passwordErr != null,
                supportingText = (passwordErr ?: if (mode == Mode.Create) "At least $MIN_PASSWORD characters, with letters and numbers." else null)?.let { { Text(it) } },
                colors = fieldColors(),
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                trailingIcon = {
                    TextButton({ showPassword = !showPassword }, modifier = Modifier.semantics {
                        contentDescription = if (showPassword) "Hide password" else "Show password"
                    }) { Text(if (showPassword) "Hide" else "Show", color = Over.Text) }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
            if (resetSent) Note("If an account uses $email, a reset link is on its way. Check your inbox.", NoteKind.Success)
            LightButton(if (mode == Mode.SignIn) "Sign in" else "Create account", busy = busy) { submit() }
            if (mode == Mode.SignIn) {
                TextButton({
                    tried = true
                    if (emailError(email) == null) scope.launch { resetSent = actions.onReset(email) }
                }, enabled = !busy, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) {
                    Text("Forgot password?", color = Over.Text)
                }
            } else Text("We'll send a link to confirm your email. You can use the app while it's on its way.",
                style = CbType.small, color = Over.Muted, modifier = Modifier.padding(top = 10.dp))
        }
        if (error != null) Note(error, NoteKind.Error)
        Text("Devnet build: agreements settle in test tokens with no monetary value. Your account opens the app; your wallet still signs every agreement and payout.",
            style = CbType.small, color = Over.Muted, modifier = Modifier.padding(top = 14.dp))
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Over.Text, unfocusedTextColor = Over.Text, errorTextColor = Over.Text, cursorColor = Over.Text,
    focusedBorderColor = Over.Text, unfocusedBorderColor = Over.Line, errorBorderColor = Over.Error,
    focusedLabelColor = Over.Text, unfocusedLabelColor = Over.Muted, errorLabelColor = Over.Error,
    focusedSupportingTextColor = Over.Muted, unfocusedSupportingTextColor = Over.Muted, errorSupportingTextColor = Over.Error,
)

@Composable
private fun LightButton(text: String, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    Button(onClick, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = 52.dp),
        shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Cb.Slate,
            disabledContainerColor = Color.White.copy(alpha = 0.6f), disabledContentColor = Cb.Slate)) {
        if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Cb.Slate); Spacer(Modifier.size(10.dp)) }
        Text(text, style = CbType.body.copy(fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center)
    }
}

@Composable
private fun GhostButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 52.dp),
        shape = RoundedCornerShape(24.dp), border = BorderStroke(1.dp, Over.Line)) {
        Text(text, style = CbType.body.copy(fontWeight = FontWeight.SemiBold), color = Over.Text, textAlign = TextAlign.Center)
    }
}

/**
 * Full-screen looping video, scaled to cover the screen and cropped at the edges. Silent;
 * plays only while [playing] and the screen is resumed. A still frame shows until the
 * first video frame renders.
 */
@Composable
fun OrbitBackground(@RawRes video: Int, playing: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    val active = playing && state.isAtLeast(Lifecycle.State.RESUMED)
    val activeNow by rememberUpdatedState(active)
    var rendered by remember { mutableStateOf(false) }
    val holder = remember { PlayerHolder() }

    Box(Modifier.fillMaxSize().semantics { invisibleToUser() }) {
        AndroidView(
            factory = { c ->
                TextureView(c).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            val mp = MediaPlayer()
                            runCatching {
                                c.resources.openRawResourceFd(video).use { fd -> mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
                                mp.setSurface(Surface(st))
                                mp.isLooping = true
                                mp.setVolume(0f, 0f)
                                mp.setOnVideoSizeChangedListener { _, vw, vh -> holder.videoW = vw; holder.videoH = vh; centerCrop(this@apply, vw, vh) }
                                mp.setOnInfoListener { _, what, _ -> if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) rendered = true; false }
                                mp.setOnErrorListener { _, _, _ -> rendered = false; true }
                                mp.setOnPreparedListener { holder.prepared = true; if (activeNow) it.start() }
                                mp.prepareAsync()
                                holder.player = mp
                            }.onFailure { mp.release() }
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = centerCrop(this@apply, holder.videoW, holder.videoH)

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            holder.release()
                            rendered = false
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                    }
                }
            },
            update = {
                val mp = holder.player
                if (mp != null && holder.prepared) runCatching { if (active && !mp.isPlaying) mp.start() else if (!active && mp.isPlaying) mp.pause() }
            },
            onRelease = { holder.release() },
            modifier = Modifier.fillMaxSize(),
        )
        AnimatedVisibility(!rendered, enter = EnterTransition.None, exit = fadeOut(tween(300))) {
            Image(painterResource(R.drawable.cb_home_orbit_poster), contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize())
        }
    }
}

private class PlayerHolder {
    var player: MediaPlayer? = null
    var prepared = false
    var videoW = 0
    var videoH = 0
    fun release() {
        runCatching { player?.release() }
        player = null
        prepared = false
    }
}

/** Scale the video to cover the view, keeping its aspect ratio and cropping the overflow equally on each side. */
private fun centerCrop(view: TextureView, videoW: Int, videoH: Int) {
    if (videoW <= 0 || videoH <= 0 || view.width <= 0 || view.height <= 0) return
    val vw = view.width.toFloat()
    val vh = view.height.toFloat()
    val scale = maxOf(vw / videoW, vh / videoH)
    view.setTransform(Matrix().apply { setScale(videoW * scale / vw, videoH * scale / vh, vw / 2f, vh / 2f) })
}
