import com.stadiamaps.api.infrastructure.Serializer
import com.stadiamaps.api.models.BulkRequest
import com.stadiamaps.api.models.BulkRequestFactory
import com.stadiamaps.api.models.LocateEdgeInfo
import com.stadiamaps.api.models.ReverseQuery
import com.stadiamaps.api.models.Route200Response
import com.stadiamaps.api.models.SearchQuery
import com.stadiamaps.api.models.SearchStructuredQuery
import com.stadiamaps.api.models.SpeedLimit
import com.stadiamaps.api.models.TraceEdge
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

internal class TestGeneratorWorkarounds {
    private val moshi = Serializer.moshi

    @Test
    fun testOsrmRouteWithoutValhallaTrip() {
        val response = assertNotNull(
            moshi.adapter(Route200Response::class.java).fromJson("""{"code":"Ok","routes":[],"waypoints":[]}""")
        )

        assertEquals(Route200Response.Code.Ok, response.code)
        assertEquals(emptyList(), response.routes)
        assertNull(response.trip)
    }

    @Test
    fun testValhallaRouteWithoutOsrmCode() {
        val response = assertNotNull(
            moshi.adapter(Route200Response::class.java).fromJson(
                """
                {"trip":{"status":0,"status_message":"Found route","units":"kilometers","language":"en-US",
                "locations":[],"legs":[],"summary":{"time":134.758,"length":0.302,"cost":1225.724,"min_lat":59.436744,
                "min_lon":24.742779,"max_lat":59.437304,"max_lon":24.746969,"has_time_restrictions":true,
                "has_toll":false,"has_highway":false,"has_ferry":false}}}
                """.trimIndent()
            )
        )

        assertEquals(0, assertNotNull(response.trip).status)
        assertNull(response.code)
    }

    @Test
    fun testTraceEdgeSpeedLimitWireValues() {
        val adapter = moshi.adapter(TraceEdge::class.java)
        val examples = listOf(
            """{"speed_limit":50}""" to SpeedLimit.Limited(50),
            """{"speed_limit":"unlimited"}""" to SpeedLimit.Unlimited,
            "{}" to null,
        )

        for ((json, expected) in examples) {
            val edge = assertNotNull(adapter.fromJson(json))
            assertEquals(expected, edge.speedLimit, json)
            assertEquals(json, adapter.toJson(edge))
        }
    }

    @Test
    fun testLocateEdgeInfoSpeedLimitWireValues() {
        val adapter = moshi.adapter(LocateEdgeInfo::class.java)
        val examples = listOf(
            """{"way_id":1,"shape":"??","speed_limit":0}""" to SpeedLimit.Limited(0),
            """{"way_id":1,"shape":"??","speed_limit":"unlimited"}""" to SpeedLimit.Unlimited,
            """{"way_id":1,"shape":"??"}""" to null,
        )

        for ((json, expected) in examples) {
            val edge = assertNotNull(adapter.fromJson(json))
            assertEquals(expected, edge.speedLimit, json)
            assertEquals(edge, adapter.fromJson(adapter.toJson(edge)))
        }
    }

    @Test
    fun testBulkQueryVariantsKeepTheirEndpointAndFields() {
        val adapter = moshi.adapter(BulkRequest::class.java)
        val jsonValueAdapter = moshi.adapter(Any::class.java)
        val examples = listOf(
            BulkRequestFactory.searchRequest(SearchQuery(text = "Tallinn")) to
                """{"endpoint":"/v1/search","query":{"text":"Tallinn"}}""",
            BulkRequestFactory.searchStructuredRequest(SearchStructuredQuery(address = "Põhja pst 27", county = "Harju")) to
                """{"endpoint":"/v1/search/structured","query":{"address":"Põhja pst 27","county":"Harju"}}""",
            BulkRequestFactory.reverseRequest(ReverseQuery(pointLat = 59.0, pointLon = 24.0)) to
                """{"endpoint":"/v1/reverse","query":{"point.lat":59.0,"point.lon":24.0}}""",
        )

        for ((request, expectedJson) in examples) {
            assertEquals(jsonValueAdapter.fromJson(expectedJson), jsonValueAdapter.fromJson(adapter.toJson(request)))
        }
    }
}
