# Releasing to Maven Central

Releases are done automatically using GitHub actions.
Just bump the version number in settings.gradle and create a GitHub release.
This will keep on working until it doesn't every few years ;)
This document is here to help when that happens.

## OpenAPI client generation

Run `./gradlew :generated-client:compileKotlin` to regenerate and compile the
SDK from the checked-in `generated-client/openapi.yaml`. When refreshing the
snapshot from upstream, review the spec diff and reapply the routing patch
described below. To download the current upstream spec and apply the patch
in one step, run `./gradlew :generated-client:patchOpenAPISpec --rerun-tasks`.
This overwrites the snapshot.

### Current workarounds

#### Valhalla and OSRM routing responses

The Kotlin generator flattens the response `oneOf` for `/route/v1` and
`/optimized_route/v1` into `Route200Response`. With the upstream requirements
in place, the generated model requires both `trip` and `code`. Moshi then
rejects an OSRM response with `"code":"Ok"` and no `trip`, and a Valhalla
response with a `trip` and no `code`. See
[OpenAPI Generator #18167](https://github.com/OpenAPITools/openapi-generator/issues/18167).

The vendored spec drops the `required` lists from `routeResponse` and
`osrmBaseApiResponse`, making these fields optional in the merged model.
`testOsrmRouteWithoutValhallaTrip` and `testValhallaRouteWithoutOsrmCode`
exercise the two response formats.

**Removal criteria.** Restore the upstream `required: [trip]` and
`required: [code]` lists once the generated client can deserialize both
fixtures with branch-specific requirements. Remove `patchOpenAPISpec` and
its SnakeYAML build dependency at that point.

#### Scalar speed limits

Kotlin `jvm-retrofit2` with Moshi generates an empty `SpeedLimit` class from
the scalar `oneOf`. That class cannot decode a JSON number such as
`"speed_limit":50` or the string `"speed_limit":"unlimited"`. Both are valid
in `traceEdge` and `locateEdgeInfo`, where the field may also be absent.
The generator's documented `oneOf` wrapper support covers other serializers.
[Kotlin generator options](https://github.com/OpenAPITools/openapi-generator/blob/v7.28.0/docs/generators/kotlin.md)

The Gradle build maps `speedLimit` to the SDK's sealed `SpeedLimit` type.
The serializer template registers its adapter in the generated default
Moshi builder. `testTraceEdgeSpeedLimitWireValues` and
`testLocateEdgeInfoSpeedLimitWireValues` cover the wire values and omission.

While the workaround is needed, refresh
`generated-client/templates/jvm-common/infrastructure/Serializer.kt.mustache`
from the matching upstream template on each generator upgrade and reapply
the adapter registration. If you supply a custom Moshi builder, start with the
SDK's `Serializer.moshiBuilder` or register `SpeedLimitAdapter.nullSafe()`.
Callers migrating from the old trace-edge `Int?` should handle
`SpeedLimit.Limited`, `SpeedLimit.Unlimited`, and an absent value.

**Removal criteria.** Remove the schema mapping, handwritten model and
adapter, and serializer template override once the stock Kotlin generator
and default Moshi setup can distinguish and round-trip both scalar branches
and preserve an absent field on both generated models. Keep the wire-format
tests and account for any public type changes in the release notes.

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

Use a clean generation when evaluating removal criteria so stale generated
classes cannot affect the result. Run the regression tests without API
credentials.

```sh
./gradlew :generated-client:clean :generated-client:test --tests TestGeneratorWorkarounds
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
