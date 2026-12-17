# Releasing to Maven Central

Releases are done automatically using GitHub actions.
Update the Maven publication version in `generated-client/build.gradle.kts` and create a GitHub release.
This will keep on working until it doesn't every few years ;)
This document is here to help when that happens.

## OpenAPI client generation

Run `./gradlew :generated-client:compileKotlin` to regenerate and compile the
SDK from the checked-in `generated-client/openapi.yaml`. The build patches a
copy in the build directory before generation. To refresh the checked-in
snapshot, run `./gradlew :generated-client:downloadOpenAPISpec --rerun-tasks`.
Set `-PopenApiSpecUrl=http://localhost:8080/openapi.yaml` to refresh it from a
local gateway. Review the spec diff before regenerating.

### Current workarounds

#### Valhalla and OSRM routing and map matching responses

Kotlin `jvm-retrofit2` with Moshi in OpenAPI Generator 7.28.0 flattens the
response `oneOf` for `/route/v1` and `/optimized_route/v1` into
`Route200Response`, and `/map_match/v1` into `MapMatch200Response`.
Branch-specific required fields leak into the merged model. For example,
Moshi rejects a Valhalla match containing a `trip` because it lacks the
OSRM-only `tracepoints` and `matchings` fields. See
[OpenAPI Generator #18167](https://github.com/OpenAPITools/openapi-generator/issues/18167).

The build-time copy drops the `required` lists from `routeResponse`,
`osrmBaseApiResponse` and the `osrmMapMatchResponse` extension. The route
and map matching tests exercise both response formats, including OpenLR
references in their respective response branches.

**Removal criteria.** Remove `patchOpenAPISpec` and the explicit SnakeYAML
dependency once the stock generated client can deserialize both response
formats with the upstream branch-specific requirements.

#### Decimal routing options

OpenAPI Generator 7.28.0's Kotlin `jvm-retrofit2` Moshi adapter serializes
`BigDecimal` as a string. For example, it sends `"speed_penalty_factor":"0.05"`
for an OpenAPI `number` property, and the gateway returns HTTP 400. The JVM
adapter template writes decimals as JSON numbers at full precision and still
accepts numbers and strings while decoding.
[Upstream adapter template](https://github.com/OpenAPITools/openapi-generator/blob/v7.28.0/modules/openapi-generator/src/main/resources/kotlin-client/jvm-common/infrastructure/BigDecimalAdapter.kt.mustache)

**Removal criteria.** Remove the template override once stock generation
passes `routeCostingDefaultsAreJsonNumbers` and `decimalAdapterKeepsPrecision`.

#### Encoded or GeoJSON linear cost factors and nearest-road floor levels

Kotlin `jvm-retrofit2` with Moshi in OpenAPI Generator 7.28.0 flattens
`linearCostFactors_inner` into a model that requires both `shape` and
GeoJSON `type` and `geometry`. A valid entry such as
`{"shape":"gtvjpBekden@wRaeH","factor":1.5}` has only the encoded form.
The same generator produces an empty class for `locateEdgeInfo_levels_inner`
and cannot decode `"levels":[-1,[0,1.5]]`.

The Gradle schema mappings and default Moshi template register adapters for
`LinearCostFactor` and `LocateEdgeLevel`. If you configure a custom Moshi
builder, start with `Serializer.moshiBuilder` to register both. The related
polymorphism limitation is tracked in
[OpenAPI Generator #18167](https://github.com/OpenAPITools/openapi-generator/issues/18167).

**Removal criteria.** Remove each mapping and adapter once the stock
generator round-trips both of its wire variants. Keep the regression tests
and account for any public type change in the changelog.

#### Scalar speed limits

The API can return `"speed_limit":50` or `"speed_limit":"unlimited"` on a
trace edge or a nearest-road edge. It can also omit the field. The old
`traceEdge` schema declared an integer even though its description allowed
`"unlimited"`, which the generated `Int?` property could not decode. Both
edge schemas now reference `speedLimit`, a `oneOf` of integer and the literal
string `"unlimited"`.

OpenAPI Generator 7.28.0's Kotlin `jvm-retrofit2` target with Moshi emits an
empty `SpeedLimit` class for that schema. Moshi treats the generated class
as a JSON object and fails with `Expected BEGIN_OBJECT` when it encounters
either scalar, causing the enclosing edge response to fail decoding. On
7.28.0, forcing `generateOneOfAnyOfWrappers=true` with Moshi emits a
Gson-based wrapper. The generator documents this option for Gson and
kotlinx.serialization on this target.
[Kotlin generator options](https://github.com/OpenAPITools/openapi-generator/blob/v7.28.0/docs/generators/kotlin.md)

The Gradle schema mapping makes both generated properties use the SDK's
handwritten `SpeedLimit?` type. The serializer template registers
`SpeedLimitAdapter` in the SDK's default Moshi builder, which Retrofit uses
to decode responses. The adapter maps JSON integers to
`SpeedLimit.Limited(value)` and `"unlimited"` to `SpeedLimit.Unlimited`, and
writes each variant back in its original JSON form. An omitted field leaves
the property `null`. Callers migrating from the old trace-edge `Int?` should
handle both variants and `null`.
`testTraceEdgeSpeedLimitWireValues` and `testLocateEdgeInfoSpeedLimitWireValues`
cover both values and omission.

If you supply a custom Moshi builder, start with the SDK's
`Serializer.moshiBuilder` or add
`.add(SpeedLimit::class.java, SpeedLimitAdapter.nullSafe())` to your builder.

**Removal criteria.** Remove the schema mapping, handwritten model and
adapter, and its registration once the stock Kotlin generator and default
Moshi setup can round-trip both scalar values and preserve an omitted field
on both generated models. Keep the wire-format tests and account for any
public type changes in the release notes.

#### Bulk geocoding request variants

The Kotlin generator combines the `bulkSearchRequest` query `oneOf` into
`BulkRequestQuery`. It cannot associate the generated query type with the
selected endpoint. For example, it allows a `text` query for `/v1/reverse`,
which expects `point.lat` and `point.lon`. See the related polymorphism
limitation in [OpenAPI Generator #18167](https://github.com/OpenAPITools/openapi-generator/issues/18167)
and the [original bulk request fix](https://github.com/stadiamaps/stadiamaps-api-kotlin/commit/8dac395abd11fb915ad0b623d066ff09c7942f44).

`BulkRequestFactory` pairs each endpoint with its typed input and copies its
fields into the generated query model. Manual copying needs to track schema
changes. For example, when structured search added `county`, the factory
silently dropped it until the field was forwarded.
`testBulkQueryVariantsKeepTheirEndpointAndFields` checks the serialized
request for search, structured search, and reverse geocoding.

**Removal criteria.** Retire the manual factory conversions once the
generated bulk request binds each endpoint to its own query type and
serializes the three fixtures with their endpoint and fields intact. Retain
the wire-format tests and document any factory API migration.

### Upgrading the generator

Refresh `generated-client/templates/jvm-common/infrastructure/Serializer.kt.mustache`
from the JVM common template for the new generator version and reapply the
adapter registrations still needed by the SDK. Remove the override once stock
generation handles all the types registered there.
[Upstream serializer template in 7.28.0](https://github.com/OpenAPITools/openapi-generator/blob/v7.28.0/modules/openapi-generator/src/main/resources/kotlin-client/jvm-common/infrastructure/Serializer.kt.mustache)

Use a clean generation when evaluating removal criteria so stale generated
classes cannot affect the result. Run the regression tests without API
credentials.

```sh
./gradlew :generated-client:clean :generated-client:test --tests TestGeneratorWorkarounds --tests TestRoutingSpec
```

## GPG

Maven Central requires all packages to be signed.
This necessarily means the headache of key management.
Fortunately keys don't need to be regenerated very often,
but here's how to do it when you need to.

First, you can generate a key as described in the [docs](https://central.sonatype.org/publish/requirements/gpg/).

To export the private key, you can run the following command (requires passpharase):

```shell
gpg --output mavencentral.pgp --armor --export-secret-key you@example.com
```
