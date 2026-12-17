package cn.happyoyster.opensdk.demo.features.travel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.happyoyster.opensdk.demo.R
import cn.happyoyster.opensdk.demo.app.ActiveTravel
import cn.happyoyster.opensdk.demo.ui.ErrorBanner
import cn.happyoyster.opensdk.demo.ui.DemoCard

@Composable
internal fun TravelScreen(
    errorMessage: String?,
    onDismissError: () -> Unit,
    travel: ActiveTravel,
    controls: @Composable (Modifier) -> Unit,
) {
    key(travel.data.encryptedTravelId) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ErrorBanner(errorMessage, onDismissError)
            controls(Modifier.fillMaxWidth().weight(1f))
        }
    }
}

@Composable
internal fun AdventureStage(
    modifier: Modifier,
    travel: ActiveTravel,
    actions: @Composable () -> Unit,
) {
    var logExpanded by rememberSaveable { mutableStateOf(travel.data.aspectRatio != "9:16") }
    BoxWithConstraints(modifier) {
        // Reserve space for the inline log and controls even on short screens.
        val videoLimit = maxHeight * 0.42f
        val controlLimit = minOf(300.dp, maxHeight * 0.45f)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TravelVideoView(travel.videoView, travel.data.aspectRatio, Modifier.heightIn(max = videoLimit))
            AdventureLogView(
                modifier = Modifier.fillMaxWidth().then(if (logExpanded) Modifier.weight(1f) else Modifier),
                expanded = logExpanded,
                onToggle = { logExpanded = !logExpanded },
            )
            DemoCard(
                Modifier.fillMaxWidth().then(if (logExpanded) Modifier.heightIn(max = controlLimit) else Modifier.weight(1f)),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    actions()
                }
            }
        }
    }
}

/** Keep the player, status and exit action outside the scrollable controls. */
@Composable
internal fun TravelStage(
    modifier: Modifier,
    travel: ActiveTravel,
    toolbar: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) {
    var logOpen by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 540.dp && maxWidth > maxHeight
        val videoHeightLimit = maxHeight * 0.38f
        val player: @Composable (Modifier) -> Unit = { playerModifier ->
            Column(playerModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TravelHeader(travel, onOpenLog = { logOpen = true })
                TravelVideoView(
                    videoView = travel.videoView,
                    aspectRatio = travel.data.aspectRatio,
                    modifier = if (wide) Modifier.weight(1f) else Modifier.heightIn(max = videoHeightLimit),
                )
                toolbar()
            }
        }
        val panel: @Composable (Modifier) -> Unit = { panelModifier ->
            DemoCard(panelModifier) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(10.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    actions()
                }
            }
        }
        if (wide) {
            val controlsWidth = (maxWidth * 0.45f).coerceIn(296.dp, 460.dp)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                player(Modifier.weight(1f).fillMaxHeight())
                panel(Modifier.width(controlsWidth).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                player(Modifier.fillMaxWidth())
                panel(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
    if (logOpen) TravelLogView(onDismiss = { logOpen = false })
}

@Composable
private fun TravelHeader(travel: ActiveTravel, onOpenLog: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                travel.world.displayName ?: stringResource(R.string.travel_title),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                travel.data.mode.rawValue,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onOpenLog) {
            Text(stringResource(R.string.sdk_call_log), style = MaterialTheme.typography.labelMedium)
        }
    }
}
