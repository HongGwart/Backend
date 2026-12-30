# Layer editing protocol v2

The editor owner (`node.layer_id`, `edge.layer_id`), actual node location
(`parent_node_id`, `floor`, `floor_order`), and the edge's `is_indoor` flag are
independent. A `FLOOR_PLAN` can register several building/floor locations. A
`SHARED_PATHS` layer has no building, and represents one named path or level;
overlapping ground paths and elevated passages belong to separate layers.

## Environment availability

The `prod` profile serves `/api/admin` and its descendants when
`HONGGWART_ADMIN_API_KEY` is set. Every request except a CORS preflight must
send that value in `X-Honggwart-Admin-Key`; otherwise it returns 401. If the
key is unset or blank, `prod` returns 404 for the whole admin namespace.

Production disables OpenAPI JSON/YAML, Swagger UI, and static resource mappings
(including direct Swagger WebJar URLs) regardless of the key. Local/dev
behavior is unchanged. `docker-compose.prod.yml` selects `prod` explicitly.

## Client contract

- Query `/api/admin/layers?protocolVersion=2` and
  `/api/admin/layers/{id}/snapshot?protocolVersion=2`.
- Poll `/api/admin/layers/{id}/revision?protocolVersion=2` for
  `{layerId, revision, referenceRevisions, protocolVersion}`. It reads scalar
  revisions without loading graph entities or image contents; compare both the
  current and reference revisions before fetching another full snapshot.
  The references include incoming edge owners as well as outbound endpoint
  owners, matching the snapshot contract. Older servers may return 404, in
  which case clients can fall back to snapshot polling. Protocol 3 preserves
  logical-place dependencies but currently computes them through a snapshot.
- Layer creation accepts `kind`, the existing primary building/floor fields,
  and `locations: [{buildingCode, buildingName, floor, floorOrder}]`. Shared
  layers need only `name` and `kind: "SHARED_PATHS"`.
- `PUT /api/admin/layers/{id}/locations` accepts `expectedRevision` and a full
  `locations` list. Registering a location does not require a separate drawing.
- Point `properties.location` is `{buildingNodeId, floor, floorOrder}`. Shared
  points use a null building and internal floor `"0"`/order `0`; the editor
  displays “층 없음”. These are not an altitude or a real ground-floor code.
- Snapshot saves include `protocolVersion: 2`, `expectedRevision`,
  `defaultLocation`, `referenceRevisions`, owned `geojson`, and owned `images`.
  Snapshot responses also include the current allowed `locations` list.
- Line `properties.overlayable.vertexRefs` contains either `{editorId}` for
  a local point or `{nodeId, ownerLayerId}` for an external point. Numeric
  `nodeId` is the global identity; UUIDs are only unique inside their owner.
- External point features are returned in snapshot `references`, outside the
  owned GeoJSON. Their coordinates and properties cannot be changed here.
  `referenceRevisions` includes outbound endpoint owners and incoming foreign
  edge owners. Every related revision is required, including when removing a
  reference; missing or stale revisions reject the entire save with 409.
- Line `properties.weightMode` is `AUTO` or `MANUAL`; `weights` is a per-segment
  array. A chain of n vertices has n−1 weights. Stable existing segment IDs and
  manual costs survive unrelated edits. No geometric proximity joins owners.

Images referenced from another layer remain owned and aligned there. Local
reference visibility/opacity never belongs in the snapshot's image transforms.
Snapshot reads project image metadata without the original bytes. Transform
saves update only placement columns and leave the image content/hash intact.
Unchanged graph nodes no longer trigger repeated search indexing on every save.

Legacy clients can continue editing ordinary single-location layers. Mixed,
shared, and externally connected layers (including a source drawing whose
nodes are used by another layer's edges) require v2 for writes; upgrading
does not grant legacy clients permission to reinterpret their data. Legacy
vertical-connection requests remain available for compatibility. New clients
create editable, explicitly owned connection chains through v2 snapshots.

## Explicit transfer/adoption

`GET /api/admin/graph-transfers/candidates` returns unassigned nodes/edges.
An optional `layerId` selects an existing owner instead. No name, coordinate,
or indoor flag automatically classifies a candidate.

`POST /api/admin/graph-transfers/preview` accepts:

```json
{
  "targetLayerId": 123,
  "nodeIds": [456],
  "edgeIds": [],
  "expectedRevisions": {}
}
```

The target must be `SHARED_PATHS`. Selected nodes and their incident edges,
plus explicitly selected edges, move together. Unselected building endpoints
stay in their owner and become references. Unassigned endpoints must be
explicitly selected because they cannot be referenced through an owner.

The preview returns the exact node/edge IDs, retained endpoints, changed
locations, affected owners, `expectedRevisions`, and a `previewToken`. Send
the original selection with those revisions/token to
`POST /api/admin/graph-transfers`. A changed graph or revision gives 409 and
requires a fresh preview. This also detects changes to unassigned data.

Execution is one transaction. It preserves DB IDs, aliases, facilities,
coordinates, edge attributes and weights; only ownership, selected node
locations, and chain grouping change. Partial chains are split at actual
gaps instead of joining unrelated remaining vertices.

## Routing contract

Public response fields and step enums are unchanged. Routing reads actual
node locations and explicit edges, never infers connectivity from coordinates.
An indoor common passage has `context.indoor=true` with null building/floor.
Existing EXIT/ENTER steps also describe building ownership boundaries inside
indoor passages, with corresponding passage wording. Clients must not equate
an EXIT step with an outdoor context.

Public common-node floors and unknown floor-change labels are null; the
integer order 0 is a compatibility sentinel when the label is null. Shared
stairs/elevators use neutral instructions instead of a fictitious “0층” or
an inferred direction. Same-building confirmed floors retain directional
guidance. Vertical runs split at building, owner, indoor, or direction changes.

## Migration and verification

Deploy the backend schema/API before reloading the extension. The migration
registers current primary locations and preserves existing graph/image data.
The v2 extension rejects a snapshot without `protocolVersion: 2`; an older
backend must not silently reinterpret explicit references as new local nodes.
Historical costs are kept MANUAL because imported and generated provenance
cannot be determined reliably; newly drawn segments default to AUTO.
Layer creation no longer implicitly adopts unassigned graph data.

Do not classify G/H, L/J or external stairs in a schema migration. Their actual
locations require review against current data. In particular, room names in
L4/L5 do not establish official J floor codes. Real data transfer is a separate
operator action using preview/execute.

Run `./gradlew test` with Java 21 and local Docker (PostgreSQL/Elasticsearch
Testcontainers), and `node --test tests/*.test.cjs` in Overlayable. Browser QA
must use an isolated test backend; do not write test features to the remote
working graph. Original image bytes and alignment must be unchanged.

`./gradlew workspaceBrowser` launches fresh disposable test containers and binds
the backend only to `http://127.0.0.1:18081`. Connect the extension with the
test-only key `workspace-browser-test-only`. Stop the Gradle process to remove
its containers. This launcher cannot select dev/prod profiles or databases.

### Local verification, 2026-09-29

- Backend: 233 tests passed with Java 21 and disposable PostgreSQL/Elasticsearch.
- Extension: 58 tests passed covering editor, bridge, references, transfers,
  conflicts and rejection of pre-v2 server responses.
- HTTP round trips: mixed G4/H1 locations, overlapping disconnected shared layers,
  explicit references, incoming revision checks, stale transfer rejection and
  preserved IDs/manual costs.
- Chrome/geojson.io: selected a shared layer without images, loaded a synthetic
  reference drawing, changed view opacity, saved an outdoor stair with manual
  cost 17.5, previewed/executed a transfer, and reclassified a node in a mixed
  drawing. Server readback confirmed original endpoint IDs, edge ID/cost, and
  original image bytes/alignment/opacity were preserved.
- The test tab and disposable server were stopped. No production graph was
  migrated, and no production drawing was changed.

### CI timestamp precision regression, 2026-09-29

Linux audit clocks can retain nanoseconds in the persistence context while
PostgreSQL stores timestamps rounded to microseconds. Transfer preview tokens
now compare both node and edge audit timestamps at that persisted precision,
so refreshing unchanged rows does not cause a false conflict. Audit timestamps
remain part of the token to detect data that was changed and then restored.

Regression tests force nanosecond timestamps independently of the host clock,
cover rounding down/up and rollover to the next day against PostgreSQL, and
verify that a stale preview is still rejected after data is changed and restored.

The three timestamp-rounding cases failed before the fix. After the fix,
`clean build` passed all 237 tests on both macOS ARM64 and Linux ARM64 with
Temurin 21.0.11 and Gradle 9.4.1, using disposable PostgreSQL/Elasticsearch.
