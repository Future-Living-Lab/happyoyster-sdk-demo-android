package cn.happyoyster.opensdk.demo.features.travel

import cn.happyoyster.opensdk.CreationModelValue
import cn.happyoyster.opensdk.ModeValue
import cn.happyoyster.opensdk.StartTravelData
import cn.happyoyster.opensdk.TravelStatusValue
import cn.happyoyster.opensdk.demo.R
import cn.happyoyster.opensdk.demo.app.canSendText
import cn.happyoyster.opensdk.demo.features.play.isValidAdventureDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdventureControlsTest {
    @Test
    fun presetsMatchTheReportedModelAndKeepOlderServersCompatible() {
        val original = mapOf("Space" to R.string.jump, "J" to R.string.attack, "K" to R.string.adventure_switch_stance, "L" to R.string.sprint)
        val extra = setOf(
            "Wave", "Nod", "Shake_head", "Clap", "Sit_down", "Stand_up", "Pick_up", "Put_down",
            "2horse", "2bike", "2moto", "2car", "take_shelter", "car_light", "car_horn",
        )
        for (prefix in listOf("", "pre-")) {
            val old = adventureInteractionActions("${prefix}happyoyster-1.0-adventure")
            assertEquals(original, old.associate { it.value to it.labelRes })
            val current = adventureInteractionActions("${prefix}happyoyster-2.0-adventure")
            assertEquals(original.keys + extra, current.map { it.value }.toSet())
            assertEquals(current.size, current.map { it.value }.distinct().size)
            assertTrue(current.all { it.dimension == AdventureCommandDimension.Interaction })
        }
        val legacy = adventureInteractionActions(null).associate { it.value to it.labelRes }
        assertEquals(original + ("K" to R.string.squat), legacy)
        assertTrue(adventureInteractionActions("future-adventure-model").isEmpty())
    }

    @Test
    fun durationIsOptionalAndOnlyAdventure2UsesTheKnownRange() {
        for (prefix in listOf("", "pre-")) {
            val model = "${prefix}happyoyster-2.0-adventure"
            assertTrue(isValidAdventureDuration("", model))
            for (seconds in 60..180) assertTrue(isValidAdventureDuration(seconds.toString(), model))
            for (value in listOf("59", "181", "125.0", "invalid", "2147483648")) {
                assertFalse(isValidAdventureDuration(value, model))
            }
        }
        for (model in listOf(null, "happyoyster-1.0-adventure", "future-adventure-model")) {
            assertTrue(isValidAdventureDuration("", model))
            assertTrue(isValidAdventureDuration(" 300 ", model))
            assertFalse(isValidAdventureDuration("1.5", model))
        }
    }

    @Test
    fun adventureTextFollowsTravelStatusRegardlessOfModelEcho() {
        val travel = StartTravelData("travel", "world", ModeValue.Adventure)
        for (model in listOf(null, "happyoyster-2.0-adventure", "future-adventure-model")) {
            val session = travel.copy(model = model)
            assertTrue(session.canSendText(TravelStatusValue.Running))
            assertFalse(session.canSendText(TravelStatusValue.Paused))
            assertFalse(session.canSendText(TravelStatusValue.Pending))
        }
        assertTrue(travel.copy(mode = ModeValue.Directing).canSendText(TravelStatusValue.Paused))
        assertTrue(travel.copy(mode = ModeValue.Acting).canSendText(TravelStatusValue.Paused))
        assertFalse(travel.copy(creationModel = CreationModelValue.ScriptList).canSendText(TravelStatusValue.Running))
        assertFalse(travel.copy(mode = ModeValue("unknown")).canSendText(TravelStatusValue.Running))
    }
}
