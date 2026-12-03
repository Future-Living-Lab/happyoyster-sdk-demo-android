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
    @Test fun createUsesOptionalModelAndReadsTheModelFromWorldResponses() = runBlocking {
        val requests = mutableListOf<Request>()
        val gateway = gateway(requests) { request ->
            val data = when {
                request.method == "POST" -> """{"encryptedWorldId":"new","model":"bound-model"}"""
                request.url.encodedPath.endsWith("/build-status") ->
                    """{"encryptedWorldId":"new","model":"bound-model","resolution":"720p","width":1280,"height":720}"""
                !request.url.encodedPath.endsWith("/worlds") -> """{"encryptedWorldId":"new","model":"bound-model"}"""
                request.header("X-Happy-Oyster-Mode") == "1" ->
                    """{"items":[{"encryptedWorldId":"new","model":"bound-model"},{"encryptedWorldId":"old"}]}"""
                else -> """{"items":[]}"""
            }
            """{"code":0,"data":$data}"""
        }
        for (model in listOf("  requested-model  ", "  ")) {
            val created = gateway.createWorld(
                WorldKind.Wander, "A city", "https://example.com/city.png", CameraView.FirstPerson,
                StoryResolution.P720, model = model,
            )
            assertEquals("bound-model", created.model)
            val payload = Buffer()
            requests.last().body!!.writeTo(payload)
            val body = Json.parseToJsonElement(payload.readUtf8()).jsonObject
            if (model.isBlank()) assertFalse(body.containsKey("model"))
            else assertEquals("requested-model", body.getValue("model").jsonPrimitive.content)
            assertEquals("simple", body.getValue("creationModel").jsonPrimitive.content)
        }
        val built = gateway.getBuildStatus("new", WorldKind.Wander)
        assertEquals("bound-model", built.model)
        assertEquals("720p", built.resolution)
        assertEquals(1280, built.width)
        assertEquals(720, built.height)
        val refreshed = built.mergeFrom(DemoWorld("new"))
        assertEquals(built.width, refreshed.width)
        assertEquals(built.height, refreshed.height)
        assertEquals("bound-model", gateway.getWorldDetail("new", WorldKind.Wander).model)
        assertEquals(listOf("bound-model", null), gateway.listWorlds(WorldKind.Wander, 1, 20).items.map { it.model })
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

    private fun gateway(requests: MutableList<Request>, body: (Request) -> String): DemoGatewayClient {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body(request).toResponseBody("application/json".toMediaType())).build()
        }.build()
        return DemoGatewayClient("https://example.com/server-api", client)
    }
}
