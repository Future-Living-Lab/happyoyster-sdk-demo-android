package cn.happyoyster.opensdk.demo.features.travel

import cn.happyoyster.opensdk.AdventureCommand
import cn.happyoyster.opensdk.CreationModelValue
import cn.happyoyster.opensdk.ModeValue
import cn.happyoyster.opensdk.StartTravelData
import cn.happyoyster.opensdk.TravelStatusValue
import cn.happyoyster.opensdk.demo.R
import cn.happyoyster.opensdk.demo.app.canSendText
import cn.happyoyster.opensdk.demo.app.isValidAdventureInstruction
import cn.happyoyster.opensdk.demo.app.supportsText
import cn.happyoyster.opensdk.demo.features.play.isValidAdventureDuration
import cn.happyoyster.opensdk.demo.gateway.WorldKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdventureControlsTest {
    private val idle = AdventureCommand("None", "None", "None")
    private val forward = TravelControlAction(R.string.forward, AdventureCommandDimension.Translation, "W")
    private val jump = adventureInteractionActions.single { it.value == "JUMP" }

    private fun AdventurePadState.holdAction(action: TravelControlAction): AdventurePadState.Press =
        requireNotNull(press(action)).also { hold(it) }

    @Test
    fun presetsMatchTheReportedModelExactly() {
        val expected = mapOf(
            "ATTACK" to R.string.attack,
            "JUMP" to R.string.jump,
            "SPRINT" to R.string.sprint,
            "STAND_UP" to R.string.adventure_stand_up,
            "CLAP" to R.string.adventure_clap,
            "SIT_DOWN" to R.string.adventure_sit_down,
            "PICK_UP" to R.string.adventure_pick_up,
            "WAVE" to R.string.adventure_wave,
            "THUMBS_UP" to R.string.adventure_thumbs_up,
            "LIGHTS_ON" to R.string.adventure_car_lights,
            "HONK" to R.string.adventure_car_horn,
        )
        val actions = adventureInteractionActions
        assertEquals(expected.size, actions.size)
        assertEquals(expected, actions.associate { it.value to it.labelRes })
        assertTrue(actions.all { it.dimension == AdventureCommandDimension.Interaction })
    }

    @Test
    fun combinedCommandsPreserveOtherHeldAxesOnRelease() {
        val pad = AdventurePadState { _, _ -> true }
        val left = pad.holdAction(TravelControlAction(R.string.left, AdventureCommandDimension.Translation, "A"))
        val ahead = pad.holdAction(forward)
        val up = pad.holdAction(TravelControlAction(R.string.rotate_up, AdventureCommandDimension.Rotation, "Mouse_Up"))
        val right = pad.holdAction(TravelControlAction(R.string.rotate_right, AdventureCommandDimension.Rotation, "Mouse_Right"))
        val clap = pad.holdAction(adventureInteractionActions.single { it.value == "CLAP" })
        val wave = pad.holdAction(adventureInteractionActions.single { it.value == "WAVE" })
        assertEquals(AdventureCommand("W_A", "Mouse_Up_Right", "WAVE"), pad.command)
        pad.release(wave)
        pad.release(right)
        assertEquals(AdventureCommand("W_A", "Mouse_Up", "CLAP"), pad.command)
        pad.release(clap)
        assertEquals(AdventureCommand("W_A", "Mouse_Up", "None"), pad.command)
        pad.release(left)
        pad.release(up)
        assertEquals(AdventureCommand("W", "None", "None"), pad.command)
        pad.release(ahead)
        assertEquals(idle, pad.command)
    }

    @Test
    fun focusLossOrLayoutChangeResetsAllHeldInputsOnceAndIgnoresOldReleases() {
        val sent = mutableListOf<AdventureCommand>()
        val pad = AdventurePadState { command, _ -> sent.add(command) }
        val oldPress = pad.holdAction(forward)
        val oldJump = pad.holdAction(jump)
        sent.clear()
        pad.reset(running = true)
        pad.reset(running = true)
        assertEquals(listOf(idle), sent)
        assertFalse(pad.frame())
        val newPress = pad.holdAction(forward)
        pad.release(oldPress)
        pad.release(oldJump)
        assertTrue(pad.isPressed(forward))
        assertEquals(AdventureCommand("W", "None", "None"), pad.command)
        pad.release(newPress)
        assertEquals(idle, sent.last())
    }

    @Test
    fun disposalNeverSendsAfterTravelEndsOrForUnconfirmedTaps() {
        val sent = mutableListOf<AdventureCommand>()
        val pad = AdventurePadState { command, _ -> sent.add(command) }
        pad.holdAction(forward)
        val tap = requireNotNull(pad.press(jump))
        sent.clear()
        pad.reset(running = false)
        pad.release(tap)
        pad.hold(tap)
        assertFalse(pad.frame())
        assertEquals(idle, pad.command)
        pad.press(jump)
        pad.reset(running = true)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun failedFrameClearsThePadAndANewHoldRestartsStreaming() {
        val sent = mutableListOf<AdventureCommand>()
        var accept = true
        val pad = AdventurePadState { command, _ ->
            sent += command
            accept
        }
        val old = pad.holdAction(forward)
        val firstLoop = pad.repeatKey
        accept = false
        assertFalse(pad.frame())
        assertEquals(null, pad.repeatKey)
        assertEquals(idle, pad.command)
        assertFalse(pad.isPressed(forward))
        assertFalse(pad.frame())
        accept = true
        pad.holdAction(forward)
        pad.release(old)
        assertTrue(pad.repeatKey !== firstLoop)
        assertTrue(pad.frame())
        assertEquals(AdventureCommand("W", "None", "None"), sent.last())
    }

    @Test
    fun scrollingCancelsInteractionAndTapSurvivesTheSdkDispatchWindow() {
        var now = 100L
        val sent = mutableListOf<AdventureCommand>()
        val pad = AdventurePadState(nowMs = { now }) { command, _ -> sent.add(command) }
        val moving = AdventureCommand("W", "None", "None")
        pad.holdAction(forward)
        val cancelled = requireNotNull(pad.press(jump))
        assertTrue(pad.frame())
        pad.release(cancelled, cancelled = true)
        assertEquals(listOf(moving, moving), sent)
        val tap = requireNotNull(pad.press(jump))
        assertTrue(pad.frame())
        assertEquals(moving, sent.last())
        sent.clear()
        pad.release(tap)
        for (elapsed in listOf(1, 16, 32, 42)) {
            now = 100L + elapsed
            assertTrue(pad.frame())
        }
        assertEquals(listOf(moving.copy(interaction = "JUMP")), sent)
        now = 148L
        assertTrue(pad.frame())
        assertEquals(moving, sent.last())
        assertEquals(2, sent.size)
    }

    @Test
    fun holdingAnInteractionActivatesItOnlyAfterTheThreshold() {
        val sent = mutableListOf<AdventureCommand>()
        val pad = AdventurePadState { command, _ -> sent.add(command) }
        val press = requireNotNull(pad.press(jump))
        assertTrue(sent.isEmpty())
        pad.hold(press)
        assertTrue(pad.frame())
        pad.release(press, cancelled = true)
        val action = idle.copy(interaction = "JUMP")
        assertEquals(listOf(action, action, idle), sent)
        assertFalse(pad.frame())
    }

    @Test
    fun durationIsOptionalAndAcceptsWholeSecondsFrom60To600() {
        assertTrue(isValidAdventureDuration(" "))
        assertTrue(isValidAdventureDuration(" 60 "))
        for (value in listOf("-1", "0", "59", "601", "125.0", "invalid", "2147483648")) {
            assertFalse(isValidAdventureDuration(value))
        }
        for (seconds in 60..600) assertTrue(isValidAdventureDuration(seconds.toString()))
    }

    @Test
    fun adventureTextRequiresARunningVersion15Session() {
        val travel = StartTravelData("travel", "world", ModeValue.Adventure)
        for (model in listOf(null, " ", "unknown", WorldKind.Story.model)) {
            val session = travel.copy(model = model)
            assertFalse(session.supportsText)
            assertFalse(session.canSendText(TravelStatusValue.Running))
        }
        val current = travel.copy(model = WorldKind.Wander.model)
        assertTrue(current.supportsText)
        assertTrue(current.canSendText(TravelStatusValue.Running))
        assertFalse(current.canSendText(TravelStatusValue.Paused))
        assertFalse(current.canSendText(TravelStatusValue.Pending))
        assertFalse(current.copy(creationModel = CreationModelValue.ScriptList).canSendText(TravelStatusValue.Running))
        assertTrue(travel.copy(mode = ModeValue.Directing).canSendText(TravelStatusValue.Paused))
        assertTrue(travel.copy(mode = ModeValue.Acting).canSendText(TravelStatusValue.Paused))
        assertFalse(travel.copy(mode = ModeValue("unknown")).canSendText(TravelStatusValue.Running))
    }

    @Test
    fun instructionLimitCountsUnicodeCodePointsAfterTrimming() {
        val maximum = "🌅".repeat(2000)
        assertTrue(" $maximum ".isValidAdventureInstruction())
        assertFalse("${maximum}x".isValidAdventureInstruction())
        assertFalse("   ".isValidAdventureInstruction())
    }
}
