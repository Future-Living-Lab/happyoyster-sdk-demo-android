package cn.happyoyster.opensdk.demo.gateway

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

class DemoGatewayClientTest {
    @Test fun sdkAndGatewayUseTheSameAdventureModelAcrossTheLifecycle() = runBlocking {
        assertEquals("happyoyster-1.5-adventure", "1".toWorldKindOrNull()?.model)
        assertEquals("happyoyster-1.0-directing", "story".toWorldKindOrNull()?.model)
        assertEquals("happyoyster-1.0-acting", "3".toWorldKindOrNull()?.model)
        assertEquals(null, "unknown".toWorldKindOrNull())
        val requests = mutableListOf<Request>()
        val gateway = gateway(requests) { request ->
            val data = when (request.url.pathSegments.last()) {
                "worlds" -> if (request.method == "POST") """{"encryptedWorldId":"new","model":"${WorldKind.Wander.model}"}"""
                    else """{"items":[{"encryptedWorldId":"new"}]}"""
                "build-status" -> """{"encryptedWorldId":"new","model":"${WorldKind.Wander.model}","resolution":"720p","width":1280,"height":720}"""
                "detail" -> """{"encryptedWorldId":"new","model":"${WorldKind.Wander.model}"}"""
                "travel-credential" -> """{"encryptedWorldId":"new","ticket":"example"}"""
                "travels" -> """{"items":[{"encryptedTravelId":"t","model":"${WorldKind.Wander.model}"}]}"""
                "temp-api-key" -> return@gateway """{"token":"example","expires_at":1234}"""
                else -> "{}"
            }
            """{"code":0,"data":$data}"""
        }
        val created = gateway.createWorld(
            WorldKind.Wander, "A city", "https://example.com/city.png", CameraView.FirstPerson, StoryResolution.P720,
        )
        assertEquals(WorldKind.Wander.model, created.model)
        val payload = Buffer()
        requests.single().body!!.writeTo(payload)
        val body = Json.parseToJsonElement(payload.readUtf8()).jsonObject
        assertFalse(body.containsKey("userAgent"))
        assertEquals(WorldKind.Wander.model, body.getValue("model").jsonPrimitive.content)
        assertEquals("720p", body.getValue("resolution").jsonPrimitive.content)
        val built = gateway.getBuildStatus("new", WorldKind.Wander)
        assertEquals(WorldKind.Wander.model, built.model)
        assertEquals("720p", built.resolution)
        assertEquals(1280, built.width)
        assertEquals(720, built.height)
        val refreshed = built.mergeFrom(DemoWorld("new"))
        assertEquals(built.width, refreshed.width)
        assertEquals(built.height, refreshed.height)
        assertEquals(WorldKind.Wander.model, gateway.getWorldDetail("new", WorldKind.Wander).model)
        assertEquals(WorldKind.Wander.model, gateway.listWorlds(WorldKind.Wander, 1, 20).items.single().model)
        gateway.getTravelCredential("new", WorldKind.Wander)
        assertEquals(WorldKind.Wander.model, gateway.listTravels(WorldKind.Wander, 1, 20).items.single().model)
        gateway.getTravelArtifacts("t", WorldKind.Wander)
        gateway.deleteWorld("new", WorldKind.Wander)
        assertEquals(8, requests.size)
        assertEquals(listOf(WorldKind.Wander.model, WorldKind.Wander.model),
            requests.mapNotNull { it.url.queryParameter("model") })
        for (req in requests) {
            assertEquals("1", req.header("X-Happy-Oyster-Mode"))
            assertEquals(null, req.header("X-Happy-Oyster-Model"))
            assertEquals(null, req.url.queryParameter("userAgent"))
        }
        gateway.mintTempApiKey()
        assertEquals(null, requests.last().header("X-Happy-Oyster-Model"))
    }

    @Test fun mismatchedAdventureResponseCannotEnterTheCurrentList() = runBlocking {
        val client = gateway(mutableListOf()) {
            """{"code":0,"data":{"items":[{"encryptedWorldId":"old","model":"other-model"}]}}"""
        }
        try {
            client.listWorlds(WorldKind.Wander, 1, 20)
            fail("Expected a model mismatch")
        } catch (e: DemoGatewayException) {
            assertEquals("MODEL_ROUTE_MISMATCH", e.errorCode)
        }
    }

    @Test fun unconfirmedRowsCannotBeTreatedAsAdventure15() = runBlocking {
        val client = gateway(mutableListOf(), confirmedRoute = null) {
            """{"code":0,"data":{"items":[{"encryptedWorldId":"old","encryptedTravelId":"t"}]}}"""
        }
        for (worlds in listOf(true, false)) {
            try {
                if (worlds) client.listWorlds(WorldKind.Wander, 1, 20)
                else client.listTravels(WorldKind.Wander, 1, 20)
                fail("Expected an unconfirmed gateway route")
            } catch (e: DemoGatewayException) {
                assertEquals("MODEL_ROUTE_MISMATCH", e.errorCode)
            }
        }
    }

    @Test fun conflictingRouteCannotOverrideTheModelInTheResponse() = runBlocking {
        val client = gateway(mutableListOf(), confirmedRoute = "wrong-model") {
            """{"code":0,"data":{"encryptedWorldId":"w","model":"${WorldKind.Wander.model}"}}"""
        }
        try {
            client.getWorldDetail("w", WorldKind.Wander)
            fail("Expected a model mismatch")
        } catch (e: DemoGatewayException) {
            assertEquals("MODEL_ROUTE_MISMATCH", e.errorCode)
        }
    }

    @Test fun listsRouteEveryModeAndNormalizeMissingMode() = runBlocking {
        val requests = mutableListOf<Request>()
        val gateway = gateway(requests) { request ->
            val mode = request.header("X-Happy-Oyster-Mode")
            val idField = if (request.url.encodedPath.endsWith("/worlds")) "encryptedWorldId" else "encryptedTravelId"
            """{"output":{"code":0,"data":{"items":[{"$idField":"record-$mode"}]}}}"""
        }
        assertEquals(listOf("wander", "story", "acting"), WorldKind.entries.map { gateway.listWorlds(it, 1, 20).items.single().mode })
        assertEquals(listOf("wander", "story", "acting"), WorldKind.entries.map { gateway.listTravels(it, 1, 20).items.single().mode })
        assertEquals(listOf("1", "2", "3", "1", "2", "3"), requests.map { it.header("X-Happy-Oyster-Mode") })
        assertEquals(listOf(WorldKind.Wander.model, null, null, WorldKind.Wander.model, null, null),
            requests.map { it.url.queryParameter("model") })
        assertEquals(listOf("1", "2", "3"), requests.take(3).map { it.url.queryParameter("mode") })
    }

    @Test fun forwardsPageAndRespectsGatewayHasMore() = runBlocking {
        val requests = mutableListOf<Request>()
        val gateway = gateway(requests) { request ->
            val mode = request.header("X-Happy-Oyster-Mode")
            val page = request.url.queryParameter("page")
            val idField = if (request.url.encodedPath.endsWith("/worlds")) "encryptedWorldId" else "encryptedTravelId"
            val hasMore = mode == "1" && page == "1"
            """{"code":0,"data":{"items":[{"$idField":"record-$mode-$page"}],"pagination":{"hasMore":$hasMore}}}"""
        }
        assertEquals(true, gateway.listWorlds(WorldKind.Wander, 1, 1).hasMore)
        assertEquals(false, gateway.listWorlds(WorldKind.Wander, 2, 1).hasMore)
        assertEquals(true, gateway.listTravels(WorldKind.Wander, 1, 1).hasMore)
        assertEquals(false, gateway.listTravels(WorldKind.Wander, 2, 1).hasMore)
        assertEquals(listOf("1", "2", "1", "2"), requests.map { it.url.queryParameter("page") })
        assertEquals(setOf("1"), requests.map { it.url.queryParameter("pageSize") }.toSet())
    }

    @Test fun missingPaginationUsesPageLengthAndInvalidEmptyPageFails() = runBlocking {
        val gateway = gateway(mutableListOf()) { request ->
            val data = if (request.url.queryParameter("page") == "1") {
                """{"items":[{"encryptedWorldId":"world"}]}"""
            } else """{"items":[],"pagination":{"hasMore":true}}"""
            """{"code":0,"data":$data}"""
        }
        assertEquals(true, gateway.listWorlds(WorldKind.Wander, 1, 1).hasMore)
        assertEquals(false, gateway.listWorlds(WorldKind.Wander, 1, 2).hasMore)
        try {
            gateway.listWorlds(WorldKind.Wander, 2, 1)
            fail("Expected invalid pagination")
        } catch (error: DemoGatewayException) {
            assertEquals("Invalid gateway pagination", error.message)
        }
    }

    @Test fun ticketCannotComeFromAConflictingApplication() = runBlocking {
        val gateway = gateway(mutableListOf(), confirmedRoute = "unexpected") {
            """{"code":0,"data":{"encryptedWorldId":"world","ticket":"example"}}"""
        }
        try {
            gateway.getTravelCredential("world", WorldKind.Wander)
            fail("Expected a model mismatch")
        } catch (error: DemoGatewayException) {
            assertEquals("MODEL_ROUTE_MISMATCH", error.errorCode)
        }
    }

    @Test fun credentialAndDetailKeepTheSelectedMode() = runBlocking {
        val requests = mutableListOf<Request>()
        val gateway = gateway(requests) { request ->
            val data = if (request.method == "POST") {
                """{"encryptedWorldId":"world","ticket":"test-ticket","expiresIn":1800}"""
            } else """{"encryptedWorldId":"world","status":"ready"}"""
            """{"code":0,"data":$data}"""
        }
        assertEquals("test-ticket", gateway.getTravelCredential("world", WorldKind.Acting).ticket)
        assertEquals("ready", gateway.getWorldDetail("world", WorldKind.Acting).status)
        assertEquals(listOf("3", "3"), requests.map { it.header("X-Happy-Oyster-Mode") })
        assertEquals(listOf("POST", "GET"), requests.map { it.method })
    }

    @Test fun numericAndSymbolicGatewayFailuresRemainStructured() = runBlocking {
        for ((wireCode, numeric, symbolic) in listOf(
            Triple("403001", 403001, null),
            Triple("\"WORLD_NOT_READY\"", null, "WORLD_NOT_READY"),
        )) {
            val gateway = gateway(mutableListOf()) { """{"code":$wireCode,"message":"not ready"}""" }
            try {
                gateway.getWorldDetail("world", WorldKind.Story)
                fail("Expected a gateway failure")
            } catch (error: DemoGatewayException) {
                assertEquals(numeric, error.code)
                assertEquals(symbolic, error.errorCode)
            }
        }
    }

    @Test fun malformedGatewayResponsesDoNotEchoTheirBodies() = runBlocking {
        val gateway = gateway(mutableListOf()) { """{"output":"private-diagnostic"}""" }
        try {
            gateway.getWorldDetail("world", WorldKind.Story)
            fail("Expected a gateway failure")
        } catch (error: DemoGatewayException) {
            assertEquals("Invalid gateway envelope", error.message)
        }
    }

    private fun gateway(
        requests: MutableList<Request>,
        confirmedRoute: String? = WorldKind.Wander.model,
        body: (Request) -> String,
    ): DemoGatewayClient {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .apply {
                    if (request.header("X-Happy-Oyster-Mode") == "1" && confirmedRoute != null) {
                        header("X-Happy-Oyster-Model", confirmedRoute)
                    }
                }
                .body(body(request).toResponseBody("application/json".toMediaType())).build()
        }.build()
        return DemoGatewayClient("https://example.com/server-api", client)
    }
}
