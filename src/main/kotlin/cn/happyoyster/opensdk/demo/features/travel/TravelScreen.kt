package cn.happyoyster.opensdk.demo.features.travel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.happyoyster.opensdk.demo.app.ActiveTravel
import cn.happyoyster.opensdk.demo.ui.ErrorBanner

@Composable
internal fun TravelScreen(
    errorMessage: String?,
    onDismissError: () -> Unit,
    travel: ActiveTravel,
    controls: @Composable (Modifier) -> Unit,
) {
    var logExpanded by rememberSaveable(travel.data.encryptedTravelId) {
        androidx.compose.runtime.mutableStateOf(travel.data.aspectRatio != "9:16")
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ErrorBanner(errorMessage, onDismissError)
        TravelVideoView(travel.videoView, travel.data.aspectRatio)
        TravelLogView(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (logExpanded) Modifier.weight(1f) else Modifier),
            expanded = logExpanded,
            onToggleExpanded = { logExpanded = !logExpanded },
        )
        controls(
            Modifier
                .fillMaxWidth()
                .then(if (logExpanded) Modifier.heightIn(max = 300.dp) else Modifier.weight(1f)),
        )
    }
}
