package cn.happyoyster.opensdk.demo.app

import android.view.SurfaceView
import androidx.annotation.StringRes
import cn.happyoyster.opensdk.CreationModelValue
import cn.happyoyster.opensdk.EndTravelData
import cn.happyoyster.opensdk.ModeValue
import cn.happyoyster.opensdk.StartTravelData
import cn.happyoyster.opensdk.TravelStatusValue
import cn.happyoyster.opensdk.demo.gateway.CameraView
import cn.happyoyster.opensdk.demo.gateway.DemoGatewayException
import cn.happyoyster.opensdk.demo.gateway.DemoTravel
import cn.happyoyster.opensdk.demo.gateway.DemoWorld
import cn.happyoyster.opensdk.demo.gateway.StoryCreationModel
import cn.happyoyster.opensdk.demo.gateway.StoryResolution
import cn.happyoyster.opensdk.demo.gateway.TempApiKey
import cn.happyoyster.opensdk.demo.gateway.WorldKind
import java.util.UUID

internal enum class DemoTab {
    Create,
    Play,
    History,
    Profile,
}

internal sealed interface PendingWorldAction {
    val worldId: String
    data class Enter(override val worldId: String) : PendingWorldAction
    data class Delete(override val worldId: String) : PendingWorldAction
}

internal data class ActiveTravel(
    val world: DemoWorld,
    val data: StartTravelData,
    val videoView: SurfaceView,
)

// The SDK maps a missing recording duration to zero while the video is processing.
internal val EndTravelData.durationPending: Boolean
    get() = status == TravelStatusValue.Completed && durationSec == 0

internal fun DemoTravel.displayDurationSec(videoDurationSec: Int?): Int? =
    durationSec?.takeIf { it > 0 } ?: videoDurationSec?.takeIf { it > 0 }

/** Status polling, instructions and exit all use the key obtained before entry. */
internal fun TempApiKey.isFresh(
    nowSec: Long = System.currentTimeMillis() / 1000L,
    travelSeconds: Int = 0,
): Boolean = token.isNotBlank() && expiresAtSec > nowSec + travelSeconds + 30L

internal fun WorldKind.tokenCoverageSeconds(maxExperienceTimeSec: Int?): Int =
    if (this == WorldKind.Wander) maxExperienceTimeSec ?: 60 else 0

/** Models sharing a gateway can use separate workspaces, even in the same region. */
internal class TravelKeyCache {
    private val keys = mutableMapOf<WorldKind, TempApiKey>()

    fun fresh(mode: WorldKind, travelSeconds: Int): TempApiKey? =
        keys[mode]?.takeIf { it.isFresh(travelSeconds = travelSeconds) }

    operator fun set(mode: WorldKind, key: TempApiKey) {
        keys[mode] = key
    }

    fun clear() = keys.clear()
}

internal fun StartTravelData.validateEntry(worldId: String, kind: WorldKind) {
    if (encryptedWorldId != worldId) {
        throw DemoGatewayException("Unexpected session world", errorCode = "WORLD_ID_MISMATCH")
    }
    if (!matchesMode(kind)) {
        throw DemoGatewayException("Unexpected session model or mode", errorCode = "MODEL_ROUTE_MISMATCH")
    }
}

internal fun StartTravelData.matchesMode(kind: WorldKind): Boolean = when (kind) {
    WorldKind.Wander -> mode == ModeValue.Adventure && model == kind.model
    WorldKind.Story -> mode == ModeValue.Directing
    WorldKind.Acting -> mode == ModeValue.Acting
}

internal val StartTravelData.supportsText: Boolean
    get() = creationModel != CreationModelValue.ScriptList && when (mode) {
        ModeValue.Adventure -> matchesMode(WorldKind.Wander)
        ModeValue.Directing, ModeValue.Acting -> true
        else -> false
    }

internal fun String.isValidAdventureInstruction(): Boolean =
    trim().let { it.codePointCount(0, it.length) in 1..2000 }

internal fun StartTravelData.canSendText(status: TravelStatusValue?): Boolean =
    supportsText && (status == TravelStatusValue.Running ||
        (mode != ModeValue.Adventure && status == TravelStatusValue.Paused))

internal data class ReferenceImageInput(
    val id: String = UUID.randomUUID().toString(),
    val value: String = "",
)

/** Inputs of the Create tab, kept together so the form travels as one value. */
internal data class CreateWorldForm(
    val worldKind: WorldKind = WorldKind.Wander,
    val cameraView: CameraView = CameraView.FirstPerson,
    val resolution: StoryResolution = StoryResolution.P720,
    val actingAspectRatio: String = "9:16",
    val prompt: String = "A floating oyster city above a calm ocean",
    val firstFrameImageUrl: String = "",
    val referenceImages: List<ReferenceImageInput> = emptyList(),
    val storyCreationModel: StoryCreationModel = StoryCreationModel.Simple,
    val scriptListPresetId: String? = null,
    val scriptListSynopsis: String = "",
    val scriptListDraft: String = "",
) {
    fun switchWorldKind(kind: WorldKind): CreateWorldForm =
        copy(worldKind = kind, storyCreationModel = StoryCreationModel.Simple)
            .clearScriptListFields()

    /** Drops image and ScriptList inputs that do not apply to the new creation mode. */
    fun clearScriptListFields(): CreateWorldForm =
        copy(
            firstFrameImageUrl = "",
            referenceImages = emptyList(),
            scriptListPresetId = null,
            scriptListSynopsis = "",
            scriptListDraft = "",
        )
}

internal sealed interface SdkDemoError {
    data class Action(
        @StringRes val actionResId: Int,
        val detail: String,
    ) : SdkDemoError

    data class Sdk(
        val code: Int,
        val detail: String,
    ) : SdkDemoError
}
