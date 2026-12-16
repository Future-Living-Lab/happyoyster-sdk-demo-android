package cn.happyoyster.opensdk.demo.features.travel

import cn.happyoyster.opensdk.AdventureCommand
import cn.happyoyster.opensdk.CreationModelValue
import cn.happyoyster.opensdk.ModeValue
import cn.happyoyster.opensdk.StartTravelData
import cn.happyoyster.opensdk.TravelStatusValue
import cn.happyoyster.opensdk.demo.R
import cn.happyoyster.opensdk.demo.app.canSendText
import cn.happyoyster.opensdk.demo.app.supportsText
import cn.happyoyster.opensdk.demo.config.ADVENTURE_15_MODEL
import cn.happyoyster.opensdk.demo.config.ADVENTURE_MODEL
import cn.happyoyster.opensdk.demo.features.play.isValidAdventureDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdventureControlsTest {
    @Test
    fun presetsMatchTheReportedModelExactly() {
        val original = mapOf(
            "SPACE" to R.string.jump,
            "J" to R.string.attack,
            "K" to R.string.adventure_switch_stance,
            "L" to R.string.sprint,
        )
        val current = mapOf(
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
        for ((model, expected) in listOf(
            "happyoyster-1.0-adventure" to original,
            "happyoyster-1.5-adventure" to current,
            null to original,
            " " to original,
        )) {
            val actions = adventureInteractionActions(model)
            assertEquals(expected.size, actions.size)
            assertEquals(expected, actions.associate { it.value to it.labelRes })
            assertTrue(actions.all { it.dimension == AdventureCommandDimension.Interaction })
        }
        assertTrue(adventureInteractionActions("future-adventure-model").isEmpty())
    }

    @Test
    fun combinedCommandsPreserveOtherHeldAxesOnRelease() {
        val held = mutableMapOf(
            AdventureCommandDimension.Translation to listOf("A", "W"),
            AdventureCommandDimension.Rotation to listOf("Mouse_Up", "Mouse_Right"),
            AdventureCommandDimension.Interaction to listOf("CLAP", "WAVE"),
        )
        assertEquals(AdventureCommand("W_A", "Mouse_Up_Right", "WAVE"), held.toAdventureCommand())
        held[AdventureCommandDimension.Interaction] = listOf("CLAP")
        held[AdventureCommandDimension.Rotation] = listOf("Mouse_Up")
        assertEquals(AdventureCommand("W_A", "Mouse_Up", "CLAP"), held.toAdventureCommand())
        held.remove(AdventureCommandDimension.Interaction)
        assertEquals(AdventureCommand("W_A", "Mouse_Up", "None"), held.toAdventureCommand())
        held.clear()
        assertEquals(AdventureCommand("None", "None", "None"), held.toAdventureCommand())
    }

    @Test
    fun durationIsOptionalAndFollowsTheWorldModel() {
        for (model in listOf(ADVENTURE_MODEL, ADVENTURE_15_MODEL, null)) {
            assertTrue(isValidAdventureDuration(" ", model))
            assertTrue(isValidAdventureDuration(" 60 ", model))
            for (value in listOf("-1", "0", "59", "601", "125.0", "invalid", "2147483648")) {
                assertFalse(isValidAdventureDuration(value, model))
            }
            for (seconds in 60..600) {
                val allowed = model == ADVENTURE_15_MODEL || seconds in listOf(60, 90, 120)
                assertEquals(allowed, isValidAdventureDuration(seconds.toString(), model))
            }
        }
    }

    @Test
    fun adventureTextRequiresARunningVersion15Session() {
        val travel = StartTravelData("travel", "world", ModeValue.Adventure)
        for (model in listOf(null, ADVENTURE_MODEL, "future-adventure-model")) {
            val session = travel.copy(model = model)
            assertFalse(session.supportsText)
            assertFalse(session.canSendText(TravelStatusValue.Running))
        }
        val current = travel.copy(model = ADVENTURE_15_MODEL)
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
