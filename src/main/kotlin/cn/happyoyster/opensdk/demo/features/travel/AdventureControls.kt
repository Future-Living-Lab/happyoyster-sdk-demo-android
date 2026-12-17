package cn.happyoyster.opensdk.demo.features.travel

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.happyoyster.opensdk.AdventureCommand
import cn.happyoyster.opensdk.demo.R
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

internal enum class AdventureCommandDimension {
    Translation,
    Rotation,
    Interaction,
}

internal data class TravelControlAction(
    val labelRes: Int,
    val dimension: AdventureCommandDimension,
    val value: String,
)

private data class TravelControlSection(
    val titleRes: Int,
    val leadAction: TravelControlAction,
    val rowActions: List<TravelControlAction>,
)

private const val COMMAND_NONE = "None"
private const val ADVENTURE_TAP_MAX_MS = 180L
// SDK 0.3.2 keeps only the latest snapshot in each 42 ms dispatch window.
private const val COMMAND_WINDOW_MS = 42L

private val travelCommandSections = listOf(
    TravelControlSection(
        titleRes = R.string.adventure_translation,
        leadAction = TravelControlAction(R.string.forward, AdventureCommandDimension.Translation, "W"),
        rowActions = listOf(
            TravelControlAction(R.string.left, AdventureCommandDimension.Translation, "A"),
            TravelControlAction(R.string.back, AdventureCommandDimension.Translation, "S"),
            TravelControlAction(R.string.right, AdventureCommandDimension.Translation, "D"),
        ),
    ),
    TravelControlSection(
        titleRes = R.string.adventure_rotation,
        leadAction = TravelControlAction(R.string.rotate_up, AdventureCommandDimension.Rotation, "Mouse_Up"),
        rowActions = listOf(
            TravelControlAction(R.string.rotate_left, AdventureCommandDimension.Rotation, "Mouse_Left"),
            TravelControlAction(R.string.rotate_down, AdventureCommandDimension.Rotation, "Mouse_Down"),
            TravelControlAction(R.string.rotate_right, AdventureCommandDimension.Rotation, "Mouse_Right"),
        ),
    ),
)

private fun interaction(labelRes: Int, key: String) =
    TravelControlAction(labelRes, AdventureCommandDimension.Interaction, key)

internal val adventureInteractionActions = listOf(
    interaction(R.string.attack, "ATTACK"),
    interaction(R.string.jump, "JUMP"),
    interaction(R.string.sprint, "SPRINT"),
    interaction(R.string.adventure_stand_up, "STAND_UP"),
    interaction(R.string.adventure_clap, "CLAP"),
    interaction(R.string.adventure_sit_down, "SIT_DOWN"),
    interaction(R.string.adventure_pick_up, "PICK_UP"),
    interaction(R.string.adventure_wave, "WAVE"),
    interaction(R.string.adventure_thumbs_up, "THUMBS_UP"),
    interaction(R.string.adventure_car_lights, "LIGHTS_ON"),
    interaction(R.string.adventure_car_horn, "HONK"),
)

private val idleCommand = AdventureCommand(COMMAND_NONE, COMMAND_NONE, COMMAND_NONE)

/** A gesture owns its key until release. Late events cannot release a newer press of the same key. */
internal class AdventurePadState(
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val send: (AdventureCommand, Boolean) -> Boolean,
) {
    class Press(val action: TravelControlAction) {
        var held = false
        val pendingTap get() = !held && action.dimension == AdventureCommandDimension.Interaction
    }

    private var pressed by mutableStateOf<Map<TravelControlAction, Press>>(emptyMap())
    private var resumeFramesAtMs = Long.MIN_VALUE
    var command = idleCommand
        private set
    var repeatKey by mutableStateOf<Any?>(null)
        private set

    fun isPressed(action: TravelControlAction): Boolean = action in pressed

    fun press(action: TravelControlAction): Press? {
        if (isPressed(action)) return null
        val press = Press(action)
        pressed = pressed + (action to press)
        // Wait for release or hold before committing an action. A finger may just be scrolling.
        return if (press.pendingTap || sendChange()) press else null
    }

    fun hold(press: Press) {
        if (pressed[press.action] !== press || press.held) return
        press.held = true
        if (press.action.dimension == AdventureCommandDimension.Interaction && !sendChange()) return
        if (repeatKey == null) repeatKey = Any()
    }

    fun release(press: Press, cancelled: Boolean = false) {
        if (pressed[press.action] !== press) return
        pressed = pressed - press.action
        if (press.pendingTap) {
            if (!cancelled && submit(command.copy(interaction = press.action.value), log = true)) {
                // Keep a held direction from immediately overwriting this one-shot action.
                resumeFramesAtMs = nowMs() + COMMAND_WINDOW_MS
            }
            return
        }
        if (pressed.values.none { it.held }) repeatKey = null
        // Direction taps already sent on press. A hold needs one final snapshot on release.
        if (press.held) sendChange() else command = currentCommand()
    }

    fun frame(): Boolean = repeatKey != null && (nowMs() <= resumeFramesAtMs || submit(command, log = false))

    fun reset(running: Boolean) {
        val needsReset = repeatKey != null && running
        pressed = emptyMap()
        repeatKey = null
        resumeFramesAtMs = Long.MIN_VALUE
        command = idleCommand
        if (needsReset) send(idleCommand, true)
    }

    private fun currentCommand(): AdventureCommand =
        pressed.values.filterNot { it.pendingTap }
            .groupBy({ it.action.dimension }, { it.action.value })
            .toAdventureCommand()

    private fun sendChange(): Boolean {
        command = currentCommand()
        return submit(command, log = true)
    }

    private fun submit(snapshot: AdventureCommand, log: Boolean): Boolean {
        if (send(snapshot, log)) return true
        reset(running = false)
        return false
    }
}

private fun List<String>.toTranslationCommand(): String {
    val vertical = lastOrNull { it == "W" || it == "S" }
    val horizontal = lastOrNull { it == "A" || it == "D" }
    return if (vertical != null && horizontal != null) {
        "${vertical}_$horizontal"
    } else {
        vertical ?: horizontal ?: COMMAND_NONE
    }
}

private fun List<String>.toRotationCommand(): String {
    val vertical = lastOrNull { it == "Mouse_Up" || it == "Mouse_Down" }
    val horizontal = lastOrNull { it == "Mouse_Left" || it == "Mouse_Right" }
    return if (vertical != null && horizontal != null) {
        "${vertical}_${horizontal.removePrefix("Mouse_")}"
    } else {
        vertical ?: horizontal ?: COMMAND_NONE
    }
}

private fun Map<AdventureCommandDimension, List<String>>.toAdventureCommand(): AdventureCommand =
    AdventureCommand(
        translation = this[AdventureCommandDimension.Translation].orEmpty().toTranslationCommand(),
        rotation = this[AdventureCommandDimension.Rotation].orEmpty().toRotationCommand(),
        interaction = this[AdventureCommandDimension.Interaction].orEmpty().lastOrNull()
            ?: COMMAND_NONE,
    )

@Composable
internal fun AdventureControls(
    running: Boolean,
    onCommand: (AdventureCommand, Boolean) -> Boolean,
) {
    val enabled = running && LocalWindowInfo.current.isWindowFocused
    val latestRunning by rememberUpdatedState(running)
    val send by rememberUpdatedState(onCommand)
    val pad = remember { AdventurePadState { command, log -> send(command, log) } }

    // A fresh repeat key lets a new hold restart the loop even after a failed frame.
    val repeatKey = pad.repeatKey
    LaunchedEffect(enabled, repeatKey) {
        if (!enabled || repeatKey == null) return@LaunchedEffect
        while (isActive) {
            withFrameNanos { }
            if (pad.repeatKey !== repeatKey || !pad.frame()) break
        }
    }

    DisposableEffect(pad, enabled) {
        onDispose { pad.reset(running = latestRunning) }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        travelCommandSections.forEach { section ->
            val title = stringResource(section.titleRes)
            Text(title, fontWeight = FontWeight.SemiBold)
            CommandButton(section.leadAction, enabled, pad, group = title)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                section.rowActions.forEach { action ->
                    CommandButton(action, enabled, pad, group = title)
                }
            }
        }
        Text(stringResource(R.string.adventure_interaction), fontWeight = FontWeight.SemiBold)
        adventureInteractionActions.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { action ->
                    CommandButton(action, enabled, pad, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CommandButton(
    action: TravelControlAction,
    enabled: Boolean,
    pad: AdventurePadState,
    modifier: Modifier = Modifier,
    group: String? = null,
) {
    val pressed = pad.isPressed(action)
    val gesture = if (enabled) {
        Modifier.pointerInput(pad, action) {
            detectTapGestures(onPress = {
                val press = pad.press(action) ?: return@detectTapGestures
                // Disposal cancels the gesture coroutine and resets the entire pad in one call.
                val released = withTimeoutOrNull(ADVENTURE_TAP_MAX_MS) { tryAwaitRelease() } ?: run {
                    pad.hold(press)
                    tryAwaitRelease()
                }
                pad.release(press, cancelled = !released)
            })
        }
    } else Modifier
    val label = stringResource(action.labelRes)
    val colors = MaterialTheme.colorScheme
    val primary = action.dimension != AdventureCommandDimension.Interaction
    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (group != null) contentDescription = "$group $label"
                if (enabled) {
                    onClick {
                        val press = pad.press(action) ?: return@onClick false
                        pad.release(press)
                        true
                    }
                } else disabled()
            }
            .then(gesture),
        shape = if (primary) MaterialTheme.shapes.small else MaterialTheme.shapes.medium,
        color = when {
            pressed -> colors.primaryContainer
            primary -> colors.primary
            else -> Color.Transparent
        },
        contentColor = when {
            pressed -> colors.onPrimaryContainer
            primary -> colors.onPrimary
            else -> colors.primary
        }.copy(alpha = if (enabled) 1f else 0.38f),
        border = if (primary) null else BorderStroke(1.dp, colors.outline),
        tonalElevation = if (primary) 2.dp else 0.dp,
    ) {
        Box(
            Modifier.padding(horizontal = if (primary) 24.dp else 4.dp, vertical = if (primary) 10.dp else 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (primary) {
                Text(label)
            } else {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
