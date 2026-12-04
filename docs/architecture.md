# Architecture

For people changing Paletter. Usage is in [api.md](api.md); data, tools and code generation are in
[data-pipeline.md](data-pipeline.md).

## Modules

- `paletter/`: the library. Hand-written code is in `src/main/java`, generated code (component API, encoders, behaviour
  keys, vanilla constants) in `src/generated/java` in the same packages, bundled data in `src/main/resources/paletter`.
- `paletter-recipes/`: the optional recipes module.
- `tools/`: the BDS pipeline, the headless capture client, the component model and the generators. Never published.
- `examples/`: runnable examples.
- `data/`: BDS captures, the component model and the add-on packs run on BDS.

## Compiling a palette

`Paletter#palette(...)` asks `PaletteCompiler` for one `Palette` per data version: vanilla data, then one `extend` per
global layer. `Palette#extend(layer)` runs the same step for a session layer; every stage a layer does not change is
shared with the parent. Stages, in order:

1. **Blocks**: vanilla states, custom blocks (`internal.component.BlockCompiler`), block fallbacks, network ids, then
   voxel shapes (`internal.shape.VoxelShapeCompiler`: vanilla, the layers', the ones Bedrock derives for custom blocks).
2. **Items**: vanilla definitions, custom items (`ItemCompiler`), overrides, item fallbacks, block items, tags.
3. **Creative**: the layout and the packet.
4. **Output**: the `Palette`, its packets and its `PaletteReport`.

## Ids

- **Canonical ids** are dense ints for the newest bundled version, shared by every protocol and stored in a hidden field
  of the key. Custom content is appended after them.
- **Runtime ids** of blocks are state hashes (`BlockHashes#hash`), equal in every version, so palettes share one
  `RegisteredBlockState` per vanilla state.
- **Resolution** maps a canonical id to what an older version sends: exact, adapted, fallback or `minecraft:unknown`.
  **Forwarding** is the reverse: content of any bundled version maps to the newest canonical id, directly, through
  `renames.txt`, or adapted.
- Custom blocks are numbered by identifier, descending (`BlockIdOrder`).

No static map holds custom keys: a client can send any identifier, so nothing may grow per identifier.

## Bundled data

`paletter/src/main/resources/paletter/`: `versions.txt`, one gzipped NBT file per version (format in
`internal.data.PaletteDataCodec`), `properties.nbt` (component data stored once with its version range), the generated
`builds.txt` and the hand-written `renames.txt`; `PaletteDataSource#bundled()` reads them. Block states, voxel shapes and
behaviour values are generated classes (`internal.vanilla.blocks`, `internal.vanilla.shapes`,
`internal.behaviour.vanilla`), not data.

## Wire-only components

Wire fields without an add-on JSON source are hand-written final classes implementing the sealed `WireOnlyItemComponent`
or `WireOnlyBlockComponent` ([API evolution](#api-evolution)), encoded by `internal.component.WireOnlyWire`. To add one: write
the class, add it to `permits`, add a case to `WireOnlyWire` and a test to `WireOnlyComponentTest`.

## Recipes

- **A new Bedrock version:** [updating.md](updating.md).
- **Adding or fixing a component:** [updating.md](updating.md#d-a-new-or-changed-component).
- **Adding a layer feature:** add the builder method, accessor, Javadoc and `@since` to `PaletteLayer` (or
  `Paletter.Builder` for a policy), apply it in the matching `PaletteCompiler` stage, record changes in `PaletteReport`,
  and test it against every bundled version next to `LayerTest` and `CustomContentTest`.

## API boundary

The API is the packages exported by [`module-info.java`](../paletter/src/module/java/module-info.java) plus the
Cloudburst types in their signatures. Not API: `dev.opencollab.paletter.internal`, anything `@Internal` (japicmp excludes
it), the bundled data format and `tools`. The jar declares `Automatic-Module-Name: dev.opencollab.paletter`;
`module-info.java` only checks the exports and is not packaged.

- Simple names are unique across the public API (a test fails on a duplicate). A generated type that would collide gets a
  `Block` or `Item` prefix (`BlockDisplayName`/`ItemDisplayName`); the newcomer is the one prefixed.
- `ApiBoundaryTest`: no exported signature uses an internal type; every exported type and public member of the
  hand-written API has `@since`.
- `:paletter:apiCompat` runs japicmp against the release in `paletter/api/released.version` (absent until the first
  release, then skipped).
- `@BedrockExperiment("<toggle>")` marks a component or field Bedrock only accepts with that toggle (ids are the constants
  of `BedrockExperiments`; `@BedrockSince`/`@BedrockUntil` give the bundled data versions whose captures have the toggle
  current). `@Experimental` also marks vanilla item overrides (`PaletteLayer.Builder#overrideItem`): their client
  behaviour is unverified.

## API evolution

**What Bedrock defines is open; what Paletter defines is closed.** A Bedrock update should cost users deprecation
warnings, not compile errors:

- **Vectors are Cloudburst's `Vector3f`.**
- **Components and recipes are final classes, not records**, so a field Bedrock adds does not break a canonical
  constructor or deconstruction pattern. They have a private constructor, `builder()` (or `of(...)`), record-style
  accessors, `toBuilder()` and value `equals`/`hashCode`/`toString`. Records stay where the shape is fixed by definition:
  `BlockShape.Box`, `PotionMix`, `ContainerMix`, the one-value forms of a union and the `Ingredient` forms.
- **Documented string values are open value classes, not enums** (`Wearable.Slot`, `Cooldown.Type`, ...): a constant
  per documented value, `of(String)` for any value, `value()`, `isKnown()`, `known()`. A value Paletter has no wire
  mapping for is left out with a report warning.
- **Sealed types Bedrock adds variants to need a `default`:** `ItemComponent`, `BlockComponent`, `BlockTrait`, the
  wire-only components, every generated union (`UvLock`, `ColorValue`, ...), `Recipe`, `Ingredient` and `CreativeNode`
  each permit a non-public sentinel class (`FutureItemComponent`, ...), so `javac` rejects a `switch` without a
  `default`. Types Paletter defines (`BedrockState`, `ItemMatcher`, `CreativePlacement`, ...) are plainly sealed.
- **Generated names are locked** by `data/model/api-history.json` (component id, JSON path, value): a recorded name is
  reused, never recomputed. A field whose JSON key Bedrock renames keeps its old accessor and setter as `@Deprecated`
  delegates. The Java type and nullability of a recorded field are locked too (a change fails generation until undone
  or, in a major release, recorded deliberately). A documented value that leaves the docs keeps its constant,
  `@Deprecated` and out of `known()`. Vanilla constants work the same through `constants-history.json`.
- **Removed components and fields stay as stand-ins:** `@Deprecated(forRemoval = true)`; a field returns its default and
  its setter does nothing; a component keeps its class and every palette leaves it out with a report warning. They go
  only in a major release.
- **Vanilla state enums** (`vanilla.state`) stay Java enums and gain constants in minor releases, so a `switch` needs a
  `default`. `BedrockBlockState#raw(BedrockState)` reads a value as Bedrock sends it and never throws. Paletter's own
  enums (`Lookup`, `PaletteReport.Level`, `CreativeCategory`) are closed.

`ApiEvolutionTest`, `RecipesEvolutionTest` and `ApiHistoryTest` hold the generator to this.

### Builders

Every builder, generated or hand-written:

- A setter of a `@NonNull` field throws `NullPointerException` on null. A setter of a `@Nullable` field takes null to
  unset it, and `setter(null)` never needs a cast (no other one-reference-parameter overload exists, now or later). Other
  forms go through the value type's factories (`uvLock(UvLock.bones(bones))`); overloads of a primitive or of several
  parameters stay.
- `build()` throws `IllegalStateException` ("X is required") for an unset required field and
  `IllegalArgumentException` for a value out of range.
- A list field has a `List` setter and a varargs setter of at least one value, so `setter(null)` and `setter(List.of())`
  always mean the `List` overload.

### Cloudburst types

Cloudburst's protocol library is an `api` dependency; its types appear in Paletter's signatures.

- Each release names one Cloudburst build, the one Geyser uses (`gradle/libs.versions.toml`).
- A minor release moves to a newer build only if the Cloudburst types in its signatures stay binary compatible;
  otherwise a major release, or, while Cloudburst has no release, a minor one named in the release notes.
- Paletter implements Cloudburst interfaces only where the codec needs them and hands out finished immutable values
  (`ResolvedItem#toItemData()` returns an `ItemData`, not a builder).

### Lifecycle of versioned content

Annotations describe where Bedrock has something; `@Deprecated` and the Paletter version describe the Java API.

| Event | Java API | Runtime |
|---|---|---|
| Content appears in a preview | `@SincePreview("26.70")`, outside the promise | served only with `previews(true)` |
| It ships in a release | `@SincePreview` goes, `@BedrockSince("26.70")` where older bundled versions lack it (a vanilla constant: Javadoc line `First in Bedrock 26.70`) | served from 26.70 |
| Bedrock removes or renames it | `@Deprecated` and `@BedrockUntil("26.90")` (renamed field: a delegate; renamed component: `@ReplacedBy`; vanilla constant: `@Deprecated` only, a renamed one an alias) | older palettes still serve it; newer ones leave it out (a constant resolves through the fallbacks) with a report warning |
| It leaves the component model | `@Deprecated(forRemoval = true)` stand-in | every palette leaves a stand-in component out with a report warning |
| The last bundled version that has it is retired | `@Deprecated(forRemoval = true)` (set by hand until a `tools retire` command does it) | as above |
| Next major release | removed | - |

Block and item constants carry neither `@BedrockSince` nor `@BedrockUntil`: their Javadoc names the first Bedrock
release, and `@Deprecated(since)` the Paletter version that saw them go.

## Palette internals

- `build()` compiles every served version in parallel. Parts of the compile-only data (about 2.8 MB) are dropped
  afterwards and rebuilt on first need, thread safe: forwarding tables (`Lookup.RENAMED`, `explain`, `explainUnknown`) and
  `Paletter#properties`. `Palette#extend(layer)` compiles when called and caches per layer; a `ResolvedBlock` is made when
  its state is first resolved; `Ingredients.tagOf` indexes tags on first call.
- `Paletter.bundled()` is a shared instance with every bundled release, for tools and tests.
- Keys: `==` works for vanilla keys (singletons) and registered custom content (a `CustomItem` or `CustomBlock` owns its
  types, base variant and states, and a palette it is registered in hands back exactly those); other variants and keys
  for unknown identifiers are plain values. Registered entries compare by identity, one per entry per palette.
- `Palette#blockOf`: a layer override wins, then the Script API's block to item relation, then the block states in the
  creative inventory. An item that places a block but whose captured creative stacks carry none (doors, signs, beds,
  seeds, redstone, hoppers, campfires, ...) carries no block, as BDS sends it.
- Custom block items: a replacing item is a `CustomItem` with the block's identifier and a `block_placer` with
  `replace_block_item` (BDS takes the flag only for that identifier). Its category, components and id come from the
  item; in creative it is a plain stack in the item's own category, placed in the block pass. The block keeps its own
  `menu_category` (the `paletter:plain_block` capture).
- Runtime ids: vanilla items keep the bundled ids in every palette; custom items get sequential ids after them in
  registration order (Paletter's rule, not shown to be BDS's). A custom block's plain item has runtime id
  `255 - block_id`, which changes when a later layer adds blocks (BDS numbers custom blocks by identifier, descending).
- Behaviour: vanilla values are generated code, not part of `PaletteDataSource`; a custom data source gets the bundled
  values of the same version (by name, else the newest older one by protocol), and a state of such a palette gets a bundled
  block's values when it has the same properties and each value is one the bundled version has. Custom content without
  the component gets the BDS default the probe measured on the palette's version (an older release's, marked inherited,
  if that version has none; a preview's only on that preview's palettes). Sources and ranking:
  [data/behaviour/REPORT.md](../data/behaviour/REPORT.md).
- Components that change how others encode (`offhand_parity` turns `allow_off_hand` on): BDS was captured with one
  toggle at a time, so where two toggles would set the same value differently, compiling content with that component
  fails naming both.
- A component a version's BDS takes only with a toggle (`spec-gating` captures, e.g. `minecraft:multi_block` in 26.30)
  counts as that toggle's content; custom content using it without the toggle is sent with a report warning.
- `@BedrockFormat` is informational (the wire has no format version); `@ServerOnly` components are accepted by BDS but
  never sent.
- Recipes: net ids and UUIDs are stable (UUIDs derive from the recipe id and station); a test compares the packet of
  every bundled version with BDS's capture. Protocols below 2168 (26.30) read one recipe list, which `applyTo` fills in
  the order added (BDS interleaves the kinds there; the order is not compared).
- Hand-written wire fields without add-on JSON (`MiningSpeed`, `FrameCount`, `BlockPlacerIcon`, `RenderOffsets`,
  `OnPlayerPlacing`) have no capture of a non-default value and are `@Experimental`; `ScriptHooks` and `UseOnHook` are
  hand-written because the add-on JSON names components that never reach the wire. Deprecated components: the format
  sweep of `update` (`spec-format/`) decides what BDS accepts, see the table in [api.md](api.md#deprecated-components).
