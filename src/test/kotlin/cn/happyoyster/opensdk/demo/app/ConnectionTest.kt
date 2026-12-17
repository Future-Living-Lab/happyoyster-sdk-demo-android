package cn.happyoyster.opensdk.demo.app

import cn.happyoyster.opensdk.ModeValue
import cn.happyoyster.opensdk.StartTravelData
import cn.happyoyster.opensdk.demo.config.SdkDemoConfig
import cn.happyoyster.opensdk.demo.config.SdkDemoLanguage
import cn.happyoyster.opensdk.demo.config.isApiHost
import cn.happyoyster.opensdk.demo.config.isGatewayUrl
import cn.happyoyster.opensdk.demo.gateway.DemoGatewayException
import cn.happyoyster.opensdk.demo.gateway.TempApiKey
import cn.happyoyster.opensdk.demo.gateway.WorldKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionTest {
    @Test fun diagnosticLogsOmitExceptionMessagesAndKeepGatewayCodes() {
        val detail = "Image request failed for https://example.org/cover?signature=example"
        assertEquals("IllegalStateException", IllegalStateException(detail).sdkDemoLogString())
        val error = DemoGatewayException(detail, errorCode = "TEMP_KEY_TOO_SHORT")
        assertEquals("GatewayError(code=null, errorCode=TEMP_KEY_TOO_SHORT)", error.sdkDemoLogString())
    }

    @Test fun gatewayAcceptsADeploymentPrefixButRejectsCredentialsAndExtraParameters() {
        val local = " http://127.0.0.1:3000/server-api "
        assertTrue(local.isGatewayUrl(allowHttp = true))
        assertFalse(local.isGatewayUrl(allowHttp = false))
        assertFalse("HTTP://example.org/server-api".isGatewayUrl(allowHttp = false))
        assertTrue("https://gateway.example.org/demo/server-api/".isGatewayUrl())
        listOf(
            "example.org", "https://", "https://example.org:65536", "https://user:key@example.org",
            "https://example.org/path?foo=1", "https://example.org/#foo", "https://example.org/a b",
        ).forEach { assertFalse(it, it.isGatewayUrl()) }
    }

    @Test fun optionalWanderHostOnlyAppliesToWander() {
        val shared = SdkDemoConfig("https://gateway.example.org", "common.example.org", SdkDemoLanguage.English)
        for (kind in WorldKind.entries) assertEquals(shared.sdkApiHost, shared.sdkApiHostFor(kind))
        val split = shared.copy(wanderSdkApiHost = "wander.example.org")
        assertEquals("wander.example.org", split.sdkApiHostFor(WorldKind.Wander))
        assertEquals(shared.sdkApiHost, split.sdkApiHostFor(WorldKind.Story))
        assertEquals(shared.sdkApiHost, split.sdkApiHostFor(WorldKind.Acting))
        assertEquals(shared.sdkApiHost, split.copy(wanderSdkApiHost = "").sdkApiHostFor(WorldKind.Wander))
    }

    @Test fun apiHostIsABareDomainLikeTheGatewayConfiguration() {
        assertTrue("llm-example.cn-beijing.maas.aliyuncs.com".isApiHost())
        listOf("", "https://example.org", "example.org/path", "foo@bar.org", "example.org:80",
            "foo bar.org", "example..com", "example.org?x=1").forEach { assertFalse(it, it.isApiHost()) }
    }

    @Test fun keysNeedAtLeastThirtySecondsOfHeadroom() {
        assertFalse(TempApiKey("", 200).isFresh(nowSec = 100))
        assertFalse(TempApiKey("example", 130).isFresh(nowSec = 100))
        assertTrue(TempApiKey("example", 131).isFresh(nowSec = 100))
    }

    @Test fun adventureKeysCoverTheRequestedDurationAndExit() {
        val defaultSeconds = WorldKind.Wander.tokenCoverageSeconds(null)
        val longestSeconds = WorldKind.Wander.tokenCoverageSeconds(600)
        assertEquals(60, defaultSeconds)
        assertEquals(600, longestSeconds)
        assertEquals(0, WorldKind.Story.tokenCoverageSeconds(null))
        assertEquals(0, WorldKind.Acting.tokenCoverageSeconds(null))
        assertFalse(TempApiKey("example", 190).isFresh(nowSec = 100, travelSeconds = defaultSeconds))
        assertFalse(TempApiKey("example", 730).isFresh(nowSec = 100, travelSeconds = longestSeconds))
        val cached = TempApiKey("example", 731)
        assertTrue(cached.isFresh(nowSec = 100, travelSeconds = longestSeconds))
        assertFalse(cached.isFresh(nowSec = 135, travelSeconds = longestSeconds))
        assertFalse(TempApiKey(" ", 731).isFresh(nowSec = 100, travelSeconds = longestSeconds))
    }

    @Test fun switchingModelsNeverReusesAnotherWorkspaceKey() {
        val keys = TravelKeyCache()
        val now = System.currentTimeMillis() / 1000L
        val wander = TempApiKey("wander", now + 300)
        keys[WorldKind.Wander] = wander
        assertNull(keys.fresh(WorldKind.Story, 0))
        keys[WorldKind.Story] = TempApiKey("story", now + 300)
        assertNull(keys.fresh(WorldKind.Acting, 0))
        keys[WorldKind.Acting] = TempApiKey("acting", now + 300)
        assertEquals(wander, keys.fresh(WorldKind.Wander, 60))
        assertNull(keys.fresh(WorldKind.Wander, 600))
        val renewed = TempApiKey("renewed", now + 1800)
        keys[WorldKind.Wander] = renewed
        assertEquals(renewed, keys.fresh(WorldKind.Wander, 600))
        assertEquals("story", keys.fresh(WorldKind.Story, 0)?.token)
        assertEquals("acting", keys.fresh(WorldKind.Acting, 0)?.token)
        keys.clear()
        WorldKind.entries.forEach { assertNull(keys.fresh(it, 0)) }
    }

    @Test fun entryRequiresBothTheSelectedWorldAndExpectedModel() {
        val data = StartTravelData("t", "w", ModeValue.Adventure, model = WorldKind.Wander.model)
        data.validateEntry("w", WorldKind.Wander)
        val wrongWorld = assertThrows(DemoGatewayException::class.java) {
            data.validateEntry("other", WorldKind.Wander)
        }
        assertEquals("WORLD_ID_MISMATCH", wrongWorld.errorCode)
        val wrongModel = assertThrows(DemoGatewayException::class.java) {
            data.copy(model = "unexpected").validateEntry("w", WorldKind.Wander)
        }
        assertEquals("MODEL_ROUTE_MISMATCH", wrongModel.errorCode)
    }

    @Test fun onlyConfirmedAdventureSessionsCanEnterWander() {
        val data = StartTravelData("t", "w", ModeValue.Adventure)
        assertFalse(data.matchesMode(WorldKind.Wander))
        assertFalse(data.copy(model = "unexpected").matchesMode(WorldKind.Wander))
        val confirmed = data.copy(model = WorldKind.Wander.model)
        assertTrue(confirmed.matchesMode(WorldKind.Wander))
        assertFalse(confirmed.matchesMode(WorldKind.Story))
        assertFalse(confirmed.copy(mode = ModeValue.Acting).matchesMode(WorldKind.Wander))
        assertTrue(data.copy(mode = ModeValue.Directing).matchesMode(WorldKind.Story))
        assertTrue(data.copy(mode = ModeValue.Acting).matchesMode(WorldKind.Acting))
    }
}
