import com.stadiamaps.api.RoutingApi
import com.stadiamaps.api.infrastructure.ApiClient
import com.stadiamaps.api.infrastructure.Serializer
import com.stadiamaps.api.models.AutoCostingOptions
import com.stadiamaps.api.models.BicycleCostingOptions
import com.stadiamaps.api.models.CostingModel
import com.stadiamaps.api.models.CostingOptions
import com.stadiamaps.api.models.LocateEdgeInfo
import com.stadiamaps.api.models.LocateEdgeLevel
import com.stadiamaps.api.models.MapMatch200Response
import com.stadiamaps.api.models.MatrixResponse
import com.stadiamaps.api.models.RouteRequest
import com.stadiamaps.api.models.RouteSummary
import com.stadiamaps.api.models.RoutingWaypoint
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import okio.Buffer

internal class TestRoutingSpec {
    private val moshi = Serializer.moshi

    @Test
    fun routeCostingDefaultsAreJsonNumbers() {
        val api = ApiClient().createService(RoutingApi::class.java)
        val locations = listOf(
            RoutingWaypoint(59.436884, 24.742595),
            RoutingWaypoint(59.4372, 24.7473),
        )
        val autoRoute = RouteRequest(
            locations = locations,
            costing = CostingModel.auto,
            costingOptions = CostingOptions(auto = AutoCostingOptions()),
        )
        val bicycleRoute = RouteRequest(
            locations = locations,
            costing = CostingModel.bicycle,
            costingOptions = CostingOptions(bicycle = BicycleCostingOptions()),
        )
        val jsonAdapter = moshi.adapter(Map::class.java)

        fun costingOptions(request: RouteRequest, profile: String): Map<*, *> {
            val buffer = Buffer()
            assertNotNull(api.route(request).request().body).writeTo(buffer)
            val json = assertNotNull(jsonAdapter.fromJson(buffer))
            return (json["costing_options"] as Map<*, *>)[profile] as Map<*, *>
        }

        assertEquals(0.05, costingOptions(autoRoute, "auto")["speed_penalty_factor"])
        assertEquals(8.0, costingOptions(bicycleRoute, "bicycle")["steps_factor"])
    }

    @Test
    fun decimalAdapterKeepsPrecision() {
        val adapter = moshi.adapter(BigDecimal::class.java)
        val jsonNumber = "0.12345678901234567890123456789"
        val value = BigDecimal(jsonNumber)

        assertEquals(jsonNumber, adapter.toJson(value))
        assertEquals(value, adapter.fromJson(jsonNumber))
        assertEquals(value, adapter.fromJson("\"$jsonNumber\""))
    }

    @Test
    fun linearCostFactorsKeepBothWireFormats() {
        val adapter = moshi.adapter(RouteRequest::class.java)
        val jsonAdapter = moshi.adapter(Map::class.java)
        val json = """
            {
              "locations": [{"lat": 59.436884, "lon": 24.742595}, {"lat": 59.4372, "lon": 24.7473}],
              "costing": "auto",
              "linear_cost_factors": [
                {"shape": "gtvjpBekden@wRaeH", "factor": 1.5},
                {"type": "Feature", "geometry": {"type": "LineString", "coordinates": [[24.742595, 59.436884], [24.7473, 59.4372]]},
                 "properties": {"factor": 2.0}}
              ]
            }
        """.trimIndent()
        val request = assertNotNull(adapter.fromJson(json))

        assertEquals(
            jsonAdapter.fromJson(json)?.get("linear_cost_factors"),
            jsonAdapter.fromJson(adapter.toJson(request))?.get("linear_cost_factors"),
        )
    }

    @Test
    fun nearestRoadsLevelsKeepIndividualLevelsAndRanges() {
        val adapter = moshi.adapter(LocateEdgeInfo::class.java)
        val jsonAdapter = moshi.adapter(Map::class.java)
        val json = """{"way_id":1,"shape":"gtvjpBekden@wRaeH","levels":[-1,[0,1.5]]}"""
        val edge = assertNotNull(adapter.fromJson(json))

        assertEquals(listOf(LocateEdgeLevel.Single(-1.0), LocateEdgeLevel.Range(0.0, 1.5)), edge.levels)
        assertEquals(
            jsonAdapter.fromJson(json)?.get("levels"),
            jsonAdapter.fromJson(adapter.toJson(edge))?.get("levels"),
        )
    }

    @Test
    fun matrixResponseDecodesNamesAndConnectionCost() {
        val response = assertNotNull(moshi.adapter(MatrixResponse::class.java).fromJson(
            """
            {"sources":[{"lat":59.436874,"lon":24.74263,"name":"Origin"}],
             "targets":[{"lat":59.437303,"lon":24.746967,"name":"Destination"}],
             "sources_to_targets":[[{"from_index":0,"to_index":0,"time":145,"distance":0.328,
                                     "cost":873.704,"begin_heading":210.0,"end_heading":31.5}]],"units":"kilometers"}
            """.trimIndent()
        ))

        assertEquals("Origin", response.sources.single().name)
        assertEquals("Destination", response.targets.single().name)
        assertEquals(873.704, response.sourcesToTargets.single().single().cost)
    }

    @Test
    fun mapMatchDecodesLinearReferencesInBothFormats() {
        val adapter = moshi.adapter(MapMatch200Response::class.java)
        val native = assertNotNull(adapter.fromJson(
            """
            {"trip":{"status":0,"status_message":"Found route between points","units":"kilometers","language":"en-US",
                     "locations":[],"legs":[],"summary":{$summaryFields},"linear_references":["CxGYSSpEKDrvAAAF//c6Hw=="]}}
            """.trimIndent()
        ))
        val osrm = assertNotNull(adapter.fromJson(
            """
            {"code":"Ok","tracepoints":[{"location":[24.74278,59.436901],"distance":10.637,
                                         "alternatives_count":0,"matchings_index":0,"waypoint_index":0},null],
             "matchings":[{"distance":302.127,"duration":134.759,"confidence":1,"geometry":"gtvjpBekden@wRaeH",
                           "legs":[],"linear_references":["CxGYSSpEKDrvAAAF//c6Hw=="]}]}
            """.trimIndent()
        ))

        val references = listOf("CxGYSSpEKDrvAAAF//c6Hw==")
        assertEquals(references, native.trip?.linearReferences)
        assertNull(native.matchings)
        assertEquals(references, osrm.matchings?.single()?.linearReferences)
        assertNull(osrm.tracepoints?.last())
        assertNull(osrm.trip)
    }

    @Test
    fun routeSummaryKeepsShapeIndexAndFractionalFloorLevel() {
        val adapter = moshi.adapter(RouteSummary::class.java)
        val value = assertNotNull(adapter.fromJson("""{$summaryFields,"level_changes":[[3,-0.5]]}"""))

        assertEquals(listOf(listOf(3.0, -0.5)), value.levelChanges)
    }

    private val summaryFields = """"time":134.758,"length":0.302,"cost":1225.724,"min_lat":59.436744,
        "min_lon":24.742779,"max_lat":59.437304,"max_lon":24.746969,"has_time_restrictions":true,
        "has_toll":false,"has_highway":false,"has_ferry":false""".trimIndent()
}
