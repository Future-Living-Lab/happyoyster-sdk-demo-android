package cn.happyoyster.opensdk.demo.app

import cn.happyoyster.opensdk.ModeValue
import cn.happyoyster.opensdk.StartTravelData
import cn.happyoyster.opensdk.demo.config.isApiHost
import cn.happyoyster.opensdk.demo.config.isGatewayUrl
import cn.happyoyster.opensdk.demo.gateway.TempApiKey
import cn.happyoyster.opensdk.demo.gateway.WorldKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionTest {
    @Test fun gatewayAcceptsADeploymentPrefixButRejectsCredentialsAndExtraParameters() {
        assertTrue(" http://127.0.0.1:3000/server-api ".isGatewayUrl())
        assertTrue("https://gateway.example.org/demo/server-api/".isGatewayUrl())
        listOf(
            "example.org", "https://", "https://example.org:65536", "https://user:key@example.org",
            "https://example.org/path?foo=1", "https://example.org/#foo", "https://example.org/a b",
        ).forEach { assertFalse(it, it.isGatewayUrl()) }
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
