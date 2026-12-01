# Using Paletter

Goes deeper than the [README](../README.md). Method-level details are in the
[Javadoc](https://opencollab-incubator.github.io/Paletter/latest/).

## Installation

`dev.opencollab.paletter:paletter`, and `dev.opencollab.paletter:paletter-recipes` for the vanilla recipes, from
`https://repo.opencollab.dev/main`. Only `1.0.0-SNAPSHOT` is published so far ([releasing.md](releasing.md)).

```kotlin
repositories {
    maven("https://repo.opencollab.dev/main")
}

dependencies {
    implementation("dev.opencollab.paletter:paletter:1.0.0-SNAPSHOT")
    implementation("dev.opencollab.paletter:paletter-recipes:1.0.0-SNAPSHOT") // only for the recipes
}
```

## What is API

The packages exported by [`module-info.java`](../paletter/src/module/java/module-info.java), plus the Cloudburst types in
their signatures (`NbtMap`, `ItemData`, `StartGamePacket`, ...). Simple names are unique across the public API (a test
fails on a duplicate); a generated type that would collide gets a `Block` or `Item` prefix (`BlockDisplayName`/
`ItemDisplayName`), and the newcomer is the one prefixed ([Evolution](#evolution)).

Not API: anything under `dev.opencollab.paletter.internal`; anything marked `@Internal` (japicmp excludes it); the
bundled data format and the `tools` module.

`@Experimental` means the API itself is unstable. `@BedrockExperiment("<toggle>")` marks a component or field Bedrock
only accepts with that experiment toggle (ids are the constants of `BedrockExperiments`; `@BedrockSince`/`@BedrockUntil`
give the bundled data versions whose captures have the toggle current). `@Experimental` also marks vanilla item
overrides (`PaletteLayer.Builder#overrideItem`): their client behaviour is unverified
([wire-notes](wire-notes.md#overriding-vanilla-items)). `replaceComponents` has BDS's shape, `modifyComponents` merges.

Until 1.0 any build may change or remove API. `:paletter:apiCompat` runs japicmp against the release in
`paletter/api/released.version` (absent so far, so skipped). `ApiBoundaryTest` checks that no exported signature uses an
internal type and that every exported type and public member of the hand-written API has `@since`.

The jar declares `Automatic-Module-Name: dev.opencollab.paletter`; `module-info.java` only checks the exports and is not
packaged.

## Evolution

**What Bedrock defines is open; what Paletter defines is closed.** A Bedrock update should cost users deprecation
warnings, not compile errors:

- **Vectors are Cloudburst's `Vector3f`.**
- **Components and recipes are final classes, not records**, so a field Bedrock adds does not break a canonical
  constructor or deconstruction pattern. They have a private constructor, `builder()` (or `of(...)`), record-style
  accessors, `toBuilder()` and value `equals`/`hashCode`/`toString`. Records stay where the shape is fixed by definition:
  `BlockShape.Box`, `PotionMix`, `ContainerMix`, the one-value forms of a union and the `Ingredient` forms.
- **Documented string values are open value classes, not enums** (`Wearable.Slot`, `Cooldown.Type`, ...): a constant
  per documented value, `of(String)` for any value, `value()`, `isKnown()`, `known()`. A value Paletter has no wire
  mapping for is left out with a report warning. Switch over `value()` with a `default`.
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

### The promise

From 1.0, a minor release is binary and source compatible, except for what a `default` handles: a new variant of a
sealed type Bedrock extends and a new constant of a vanilla state enum. `@SincePreview`, `@Experimental` and `@Internal`
API is outside the promise. Once `released.version` names a release, `:paletter:apiCompat` checks it.

### Cloudburst types

Cloudburst's protocol library is an `api` dependency; its types appear in Paletter's signatures (`RegisteredBlockState`
is a `BlockDefinition`, `RegisteredItem` an `ItemDefinition`, registries are `DefinitionRegistry`s).

- The promise covers Paletter's types; Cloudburst types keep Cloudburst's compatibility (none for the `3.0.0.Beta`
  snapshots).
- Each release names one Cloudburst build, the one Geyser uses (`gradle/libs.versions.toml`); consumers should not pick
  another.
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

## Loading

`Paletter.builder()...build()` compiles the palette of every served version in parallel before it returns (vanilla data,
voxel shapes, id and resolution tables, preview keys, and behaviour values unless `behaviour(false)`). After that no
lookup reads or builds data. Narrow `versions(...)` to compile fewer. A client whose protocol needs a version that is not
served is refused, never served an older one: `palette(protocol)` and `version(protocol)` throw
`IllegalArgumentException`; `supports(protocol)` tells beforehand. A protocol newer than the newest data gets the newest
palette and a `NEWER_PROTOCOL` report note.

Still built on first use, thread safe:

- Parts of the compile-only data are dropped after `build()` (about 2.8 MB) and rebuilt on first need: forwarding tables
  (`Lookup.RENAMED`, `explain`, `explainUnknown`), `Paletter#properties`.
- `Paletter.bundled()` builds a shared instance with every bundled release, for tools and tests; a server builds its own.
- `Palette#extend(layer)` compiles when called and caches per layer.
- A `ResolvedBlock` is made once, when its state is first resolved.
- `Ingredients.tagOf` indexes a palette's tags on first call; `VanillaRecipes.of(version)` reads a version's recipes.

## Keys and lookups

Keys are identities; `equals` always works. `==` also works for vanilla keys (singletons) and for registered custom
content: a `CustomItem` or `CustomBlock` owns its types, base variant and states, and a palette it is registered in
hands back exactly those. Other variants of a custom item (`ruby.type().variant(5)`) are equal, not identical. A key for
an unknown identifier is a plain value, not interned. Registered entries compare by identity, one per entry per palette.

`blockState`, `itemVariant`, `itemType`, `blockType`, `...Of` return keys; `...Definition` return definitions (what is
sent); `resolve` returns a resolution (`ResolvedBlock`, `ResolvedItem`). One rule per kind of argument:

- **A key** (`resolve`, `blockDefinition(state)`, `runtimeId(state)`): what this palette sends, fallbacks applied. Never
  null; throws `IllegalArgumentException` where nothing can be sent (a custom block of a layer the palette lacks, an item
  the version lacks with `Fallbacks.NONE`). The `orElse` overload returns its default instead.
- **An identifier, NBT, state values or runtime id** (`blockState(...)`, `itemVariant`, `itemType`, `blockType`,
  `blockDefinition(int)`, `itemDefinition(String | int)`, `resolveBlock(int)`): what the palette itself has, never a
  fallback; null otherwise. Client data never makes a lookup throw.
- **A relation** (`blockOf`, `itemOf`, `experimentOf`): null where there is none.

| Lookup | Returns |
|---|---|
| `blockState(NbtMap, Lookup)`, `itemVariant(identifier, aux, Lookup)`, `itemType(identifier, Lookup)`, `blockType(identifier, Lookup)` | The key if the `Lookup` accepts the content in this version, else null. |
| `blockState(identifier, values, Lookup)` | Same, from state values (`Map<String, Object>` of `Boolean`, `Integer`, `String`; all states given) without building NBT. `BedrockBlockState#values()` has this shape. Without a palette, `type.stateOf(values)` finds the state of a constant or custom type. |
| `runtimeId(state)` / `runtimeId(state, orElse)` | The state hash. |
| `blockDefinition(state)` / `(state, orElse)` | The `RegisteredBlockState` sent, after adapting and fallbacks. Only a custom block of a layer the palette lacks can be missing. |
| `resolve(BedrockBlockState)` | A `ResolvedBlock`: `definition()`, `kind()` (`ResolutionKind`: `EXACT`, `ADAPTED`, `FALLBACK`, `DEFAULT`, `MISSING`; `fallback()` is true for the last three) and `behaviour()`. |
| `resolve(BedrockItemVariant)` | What `encode` would send, without building `ItemData`: `kind()` (`EXACT`, `FALLBACK`, `DEFAULT`), `behaviour()`, `variant()` (the one sent). Throws only where nothing is sent. |
| `resolveBlock(int)` | The `ResolvedBlock` of a block this palette sends, by runtime id, or null. |
| `blockState(BlockDefinition)`, `blockState(int)`, `blockDefinition(int)`, `itemDefinition(int)` | By runtime id (negative for a custom block's plain item), or null. For ids a server stores itself, e.g. chunk palettes. |
| `itemDefinition(String)` | The `RegisteredItem` for an identifier, or null. No fallbacks. `itemDefinitions()` lists all in runtime id order, `itemTags()` the tags. |
| `blockOf(BedrockItemVariant)` | The key of the block an item is sent with, or null. |
| `itemOf(BedrockBlockType)` | The block's own item for a custom block, else the bundled relation; null if none. Whether pick block gives this item is unverified. |
| `encode(BedrockItemStack)` / `decode(ItemData)` | The `ItemData` with fallbacks applied / the stack a client sent, or null. A decoded variant is always one the palette knows; an aux naming no variant gives the base variant and the client's value stays in `BedrockItemStack#aux()`. |
| `explain(...)` | A readable explanation of how a state or item resolves. |

`Lookup.EXACT` accepts only content as written in the palette's own version; `Lookup.RENAMED` also maps content of an
older bundled version forward (`renames.txt`, changed state keys). A changed shape is adapted (a key the newest block
added gets its default, a removed one is dropped), but a value the block lacks for a key it still has, or a combination
it lacks, is no match: untrusted input is not reset to defaults. `explainUnknown(..., Lookup)` says why a lookup
returned null. Content of the palette's layers is always accepted.

A palette sees exactly what it has: lookups return null for content newer than its version, removed with
`removeItemTypes`, or behind an experiment it does not enable. For keys that resolve through fallbacks on every version,
look up on the newest palette (`allExperiments()` enables all) or use the constants. Using `Lookup.RENAMED` on the newest
palette keeps a mapping written against 26.50 working when 26.60 becomes the newest.

`Palette#blockOf`: a layer override wins, then the Script API's block to item relation, then the block states in the
creative inventory. An item that places a block but whose captured creative stacks carry none (doors, signs, beds, seeds,
redstone, hoppers, campfires, ...) carries no block, as BDS sends it.

**Custom block items.** A custom block owns its item: `CustomBlock.Builder#item` takes `BlockItem.SIMPLE`, `NONE` or
`BlockItem.custom(item -> item.component(...))`. A replacing item is a `CustomItem` with the block's identifier and a
`block_placer` with `replace_block_item` (BDS takes the flag only for that identifier); written as a separate
`CustomItem` it must be registered in the same layer (otherwise compiling throws `PaletteException`). Its category,
components and id come from the item; in creative it is a plain stack in the item's own category, placed in the block
pass. The block keeps its own `menu_category` (the `paletter:plain_block` capture).

**Runtime ids.** Vanilla items keep the bundled ids in every palette; custom items (replacing ones included) get
sequential ids after them in registration order (Paletter's rule, not shown to be BDS's). A custom block's plain item has
runtime id `255 - block_id`, negative, and it changes when a later layer adds blocks (BDS numbers custom blocks by
identifier, descending). Read ids from the palette; never keep them across layers.

## Vanilla constants

`dev.opencollab.paletter.vanilla` has generated constants for the newest bundled release: `BedrockBlocks`,
`BedrockStates`, `BedrockItems`, `BedrockPotionTypes`, `BedrockExperiments` (toggle ids as Strings), and enums for string
states in `vanilla.state`. They are objects that load nothing until used.

```java
BedrockBlockState door = BedrockBlocks.WOODEN_DOOR.state()
    .with(BedrockStates.CARDINAL_DIRECTION, CardinalDirection.NORTH)
    .with(BedrockStates.OPEN_BIT, true)
    .build();
CardinalDirection facing = door.get(BedrockStates.CARDINAL_DIRECTION);
```

Byte states with values 0 and 1 are `BoolState`, integer states `IntState`, string states `EnumState`. Custom block
properties can use the same state constants when the names match.

When Bedrock removes content its constant stays, deprecated (`isAvailable()` false): palettes that have it send it, the
others resolve it through the fallbacks. A removed block keeps its last states; a renamed identifier keeps its old
constant as an alias. `@since` is the Paletter version that added the constant; `First in Bedrock` names the first bundled
release that has the content without an experiment (none for older content). `@Education` marks Education content.

An item is a type and an aux, a `BedrockItemVariant`. Methods that mean one item (`Palette#resolve`, `blockOf`,
`BedrockItemStack.of`, `ItemFallback.of`, recipe results) take a variant or a type (a type stands for its base variant):
`palette.resolve(BedrockItems.APPLE)`. Methods where a type could mean all its variants take only a variant, and the whole
type has a method of its own name: `Fallbacks.Builder#item` / `itemType`, `ItemMatcher.of` / `anyVariantOf`,
`CreativePlacement.after` / `afterAnyVariantOf`. There is no common supertype, so a collection of items is a collection of
variants.

`type.variant(aux)` is never null (an aux the data does not name gives a plain variant) and loads no data. Items whose
variants BDS names have typed getters: potions and the tipped arrow take a potion type
(`BedrockItems.POTION.withEffect(BedrockPotionTypes.LONG_NIGHTVISION)`, throws for a type the item lacks), beds and
banners a getter per colour (`BedrockItems.BED.silver()`). Names are BDS's spellings, taken from the Script API. Base and
named variants are the same object as `type.variant(aux)`, so `==` holds for them; compare other auxes with `equals`.

## Components

Custom items and blocks use Bedrock's add-on component model as generated Java: one final class per component
(`minecraft:durability` is `Durability`), nested classes for objects, open value classes for string values, and builders
that apply documented defaults and check the ranges BDS enforces. Make one with `builder()` or `of(...)`, read it with
record-style accessors. `Slot.of("slot.armor.new")` takes a value newer than Paletter.

```java
CustomBlock lamp = CustomBlock.builder("example:lamp")
    .property(BlockProperty.bool("example:lit"))
    .trait(PlacementDirection.builder().enabledStates(PlacementDirection.EnabledStates.CARDINAL_DIRECTION).build())
    .component(Geometry.of("minecraft:geometry.full_block"))
    .component(CollisionBox.builder().boxes(CollisionBox.Entry.builder().origin(-8, 0, -8).size(16, 8, 16).build()).build())
    .permutation("q.block_state('example:lit')", LightEmission.of(10))
    .menuCategory(CreativeCategory.CONSTRUCTION)
    .build();
```

Field names are the add-on JSON keys in camelCase; wherever the model takes a block or item name, vanilla constants work.
Javadoc comes from the creator documentation, with:

- `@BedrockFormat`: the minimum add-on `format_version`. Informational: the wire has no format version.
- `@ServerOnly`: BDS accepts it but never sends it; encoders write nothing.
- `@Deprecated` with `@ReplacedBy`: deprecated by the docs or rejected by BDS.

A field that cannot be sent in a palette's protocol is left out with a `Palette#report()` warning; compiling never fails
because of the Bedrock version.

### Deprecated components

A deprecated component keeps its class (`@Deprecated`, `@ReplacedBy`) only if BDS sends something for it at some format.
Otherwise it has no class and the Javadoc of `BlockComponent` / `ItemComponent` lists it as retired. BDS decides: the
format sweep of `update` (`spec-format/`) puts each rejected component at every known format beside a control.

| Component | Replacement | Class | State |
|---|---|---|---|
| block `minecraft:block_light_absorption` | `light_dampening` | kept | BDS upgrades it at formats 1.10.0 to 1.16.100 |
| block `minecraft:block_light_emission` | `light_emission` | kept | BDS upgrades it at formats 1.10.0 to 1.18.10 |
| block `minecraft:bone_visibility` | the `bone_visibility` field of `geometry` | retired | rejected at every format |
| block `minecraft:breathability` | none documented | retired | rejected at every format |
| block `minecraft:destroy_time` | `destructible_by_mining` | kept | BDS upgrades it at older formats |
| block `minecraft:explosion_resistance` | `destructible_by_explosion` | retired | not on the wire (white-box: no such component; `destructible_by_explosion` is server only) |
| block `minecraft:queued_ticking` | `tick` | retired | not on the wire (white-box: `network: false`) |
| block `minecraft:random_ticking` | none documented | retired | not on the wire (white-box: `network: false`) |
| block `minecraft:unit_cube` | none documented | retired | rejected at every format |
| item `minecraft:chargeable` | `use_modifiers` | retired | accepted at formats 1.20.30 and 1.20.40, nothing sent |
| block and item `minecraft:custom_components` (the list of names) | the object form | not generated | accepted up to format 1.21.80; the API offers only the object form |
| item `minecraft:render_offsets` | none documented | kept (hand-written `RenderOffsets`) | nothing sent at any format; kept for what the client takes from it (Geyser's render offsets) |
| item `minecraft:seed` | `block_placer` | retired | sent only inside an old-style item (formats below 1.16.100), which Paletter does not write |
| item `minecraft:use_duration` | `use_modifiers` | kept | BDS upgrades it from format 1.20.20 on |
| item `minecraft:weapon` | `damage`, `cooldown`, `durability` | retired | accepted at formats 1.20.30 and 1.20.40, nothing sent |

`MiningSpeed`, `FrameCount`, `RenderOffsets` and `OnPlayerPlacing` are hand-written wire fields Geyser needs, with no
add-on JSON form and so no BDS capture to verify them against. `ScriptHooks` (block `custom_components`) and `UseOnHook`
(item `publisher_on_use_on`) are hand-written because the add-on JSON is component names that never reach the wire; the
spec capture will check them after the next recapture. `RenderOffsets` and `OnPlayerPlacing` are retired from the add-on
format. All four are `@Experimental`.

For a wire field Paletter does not model, `RawItemComponent.of(key, nbt)` and `RawBlockComponent.of(key, nbt)`
(`@Experimental`) merge NBT into the component data after every other component, so their keys win:
`RawItemComponent.of("minecraft:block_placer", {canUseBlockAsIcon: 0b})`. Nothing checks raw NBT against a version.

## The creative inventory

`CreativeLayout` holds, per category, ordered `CreativeGroup`s and loose `CreativeItem`s. Items are stacks, so one layout
serves every version. Layers edit it relative to existing content:

```java
PaletteLayer.builder("server").creative(editor -> {
    editor.insert(stack).after(ItemMatcher.id("minecraft:hopper_minecart"));
    editor.move(ItemMatcher.namespace("example")).loose(CreativeCategory.ITEMS);
    editor.remove(ItemMatcher.of(BedrockItems.EMPTY_MAP.variant(2)));
});
```

A custom item or block has a `menu_category` (`ItemMenuCategory`, `BlockMenuCategory`: category, group,
`hiddenInCommands`). As in BDS it alone decides whether the item is in the creative inventory and where, under every
ordering: absent or category null means not in it. `menuCategory(CreativeCategory[, group])` is a shortcut. A block and
the item that replaces its item each have their own.

A `CreativePlacement` adjusts only the position within the category and group: `DEFAULT`, `FIRST`,
`after(ItemMatcher | BedrockItemVariant)` / `afterAnyVariantOf(type)`, `before(...)` / `beforeAnyVariantOf(type)`, set
with `creativePlacement(placement)`. An anchor that matches nothing falls back to the default position with a report
warning. `CreativeOrdering` (on `Paletter.Builder`) only decides order, never presence; the default `BDS` puts content
where BDS puts add-on content ([wire-notes.md](wire-notes.md#creative-inventory-order)). `CreativeContent` produces a
valid packet: categories in client order, items the version lacks and empty groups dropped (they crash the client),
network ids from 1.

## Fallbacks and experiments

Content an older version lacks resolves to, in order: a fallback for that version, a fallback for every version, then
`minecraft:unknown` for blocks and items. `Fallbacks.NONE` turns the default off.

```java
Fallbacks fallbacks = Fallbacks.builder()
    .block(BedrockBlocks.ICICLE, BedrockBlocks.STONE)
    .itemType(version, BedrockItems.POPLAR_BOAT, ItemFallback.of(BedrockItems.BIRCH_BOAT))
    .block(version, BedrockBlocks.POPLAR_LOG, BlockFallback.of(BedrockBlocks.BIRCH_LOG).forced())
    .build();
```

An item fallback is an exact variant: `ItemFallback.of(BedrockItems.BIRCH_BOAT)` sends the base variant of that type.
`itemType(type, fallback)` covers every variant, `item(variant, fallback)` one variant (checked first).
`blockAndItem(block, replacement)` sets both. `.forced()` replaces content even in versions that have it. Paletter ships
no fallbacks; `./gradlew :tools:run --args="dev fallback-gaps"` lists what each older version lacks.

Content a version only has behind an experiment toggle is missing by default: lookups do not find it, it resolves through
the fallbacks and creative leaves it out. Its items stay in the item registry (BDS registers them without experiments
too); only `itemDefinition(String)` treats them as missing. `Paletter.builder().experiments("y_2026_drop_3")` enables a
toggle in every version, `experiments(version, "...")` in one (an unserved version makes `build()` throw). Calls add up.
`allExperiments()` enables every toggle that gates content, except `voxel_shapes`, which needs an explicit
`experiments("voxel_shapes")`. A component a version's BDS takes only with a toggle (`spec-gating` captures, e.g.
`minecraft:multi_block` in 26.30) counts as that toggle's content: custom content using it without the toggle is still
sent, with a report warning.

`paletter.experimentStatuses(version)` gives the always-on, current and retired toggles of a version's BDS capture;
`exists(toggle)` tells whether one is always on or current. `palette.sentExperiments()` is what that palette's clients
get, and what `applyTo` adds to the start game and resource pack stack packets: the always-on toggles plus the enabled
current ones. An enabled toggle the version does not have current is dropped with a report line, so one list serves every
version:

```java
Paletter paletter = Paletter.builder().experiments(BedrockExperiments.UPCOMING_CREATOR_FEATURES).build();
List<String> toSend = paletter.palette(protocol).sentExperiments();
```

An enabled toggle is sent where it is current even if it gates no content there. A data source without `experiments.txt`
has null `experimentStatuses` and `sentExperiments()` throws.

Toggles that change how components are encoded (`offhand_parity` turns `allow_off_hand` on) apply together. BDS was
captured with one toggle at a time, so where two would set the same value differently, compiling content with that
component (or vanilla items two toggles change differently) fails, naming both toggles.

## Previews

Preview versions are marked `preview` in `versions.txt` (`DataVersion#isPreview()`) and served only by
`Paletter.builder().previews(true)` (a setting of the instance). Generated API only a preview has is marked
`@SincePreview("26.70")`; the constants exist either way but are linked to the newest release, so never `isAvailable()`.
The preview's palette sends the item or block itself; every other palette resolves it through the fallbacks. A preview
block constant carries the preview's states. The mark goes away when the release has it. A constant a newer preview drops
stays, deprecated and still marked.

## Behaviour

Behaviour belongs to a palette, not a definition. It is reached through `Palette#resolve(BedrockBlockState)`
(`ResolvedBlock`) or `Palette#resolve(BedrockItemVariant)` (`ResolvedItem`), each with `behaviour()`: values BDS uses but
never sends (friction, destroy time, collision and outline shapes, light, max stack size, ...).

```java
float ice = palette.resolve(BedrockBlocks.BLUE_ICE.defaultState()).behaviour().get(BlockBehaviour.FRICTION);
BlockShape stairs = palette.resolve(state).behaviour().get(BlockBehaviour.COLLISION_SHAPE);
int eating = palette.resolve(BedrockItems.APPLE).behaviour().get(ItemBehaviour.USE_DURATION);
String why = palette.resolve(state).behaviour().explain(BlockBehaviour.FRICTION);
```

- Keys are the constants of `BlockBehaviour` and `ItemBehaviour`; number and boolean keys return primitives. Resolutions
  may be shared by states that resolve alike and `ResolvedItem` hands out a new `ItemValues` handle per call: compare with
  `equals`, not `==`.
- A resolution carries the values of what is sent: a fallback state has its replacement's values.
- `get` throws `IllegalStateException` when no value is known; `getOrElse(key, fallback)` and `has(key)` avoid that. Keys
  are typed by whose values they read (`FloatKey<BlockValues>`), so a block key does not compile against `ItemValues`.
- Values belong to the palette: a newer capture can change a value for one version only. An extended palette shares its
  base's values for what it did not change.
- `explain` returns one line for debugging (value, source and capture, whether set by the user, inherited, post-processed
  or disputed). Not a format to parse.
- Custom blocks and items answer from their components (`Friction`, `LightEmission`, `CollisionBox`, `MaxStackSize`, ...);
  a key without its component gets the BDS default measured by the behaviour probe.
- Shapes are those of one state; shapes that depend on neighbours or position (plant offsets) are up to you.
- `behaviour(false)` on the builder switches values off: nothing is loaded, resolutions work, `get`, `getOrElse`, `has`
  and `explain` throw `IllegalStateException`.
- The vanilla values are generated code in the library, not part of the `PaletteDataSource`: a custom data source gets
  the bundled values of the same version (by name, else the newest older one by protocol) and cannot bring its own. A
  state of such a palette gets a bundled block's values when it has the same properties and each value is one the bundled
  version has.

Sources, ranking and custom block defaults: [data/behaviour/REPORT.md](../data/behaviour/REPORT.md).

## Voxel shapes

Voxel shapes are culling shapes (the faces a block hides of its neighbours), not collision shapes (those are the
`COLLISION_SHAPE` and `OUTLINE_SHAPE` behaviour keys). A palette has the vanilla shapes BDS sends for its version; layers
add custom ones that custom blocks name in `minecraft:geometry`:

```java
PaletteLayer.builder("content")
    .voxelShape("example:post", VoxelShape.ofBoxes("example:post", 6 / 16f, 0, 6 / 16f, 10 / 16f, 1, 10 / 16f))
    .block(CustomBlock.builder("example:post")
        .component(Geometry.builder().identifier("geometry.post").cullingShape("example:post").build())
        .build());
```

`palette.voxelShapesPacket()` is byte for byte what BDS sends for the same content, including the shapes derived for
custom blocks. Send it to every client before start game, also without custom shapes. A palette whose version has no
vanilla shapes fails to build with a `PaletteException`. `VoxelShape.ofBoxes` rejects what BDS rejects. In 26.30 the
vanilla shapes are behind the `voxel_shapes` experiment. Registry details: [wire-notes.md](wire-notes.md#voxel-shapes).

## Recipes

The optional `paletter-recipes` module has the vanilla crafting, smelting, smithing and brewing recipes of each data
version and encodes them for a palette. `:paletter` never depends on it.

```java
VanillaRecipes vanilla = VanillaRecipes.of(palette.version());
CraftingData data = CraftingData.builder(palette)
    .recipes(vanilla.recipes()).potionMixes(vanilla.potionMixes()).containerMixes(vanilla.containerMixes())
    .build();
data.applyTo(craftingDataPacket);
```

`build()` never throws. Items resolve through the palette (layers included); tags are `palette.itemTags()`. A recipe with
an item the palette lacks, a tag without items, or a missing result block state is dropped, as BDS drops it:
`data.dropped()` lists them and `data.netId(recipe)` is -1. Net ids are 1, 2, ... in the order added; UUIDs derive from
the recipe's id (and station), so they are stable. Apart from those the packet is what BDS sends for the same palette (a
test compares every bundled version with BDS's capture). `applyTo` sets `cleanRecipes`. Protocols below 2168 (26.30) read
one recipe list instead of one per kind, so `applyTo` fills that too in the order added (BDS interleaves the kinds there;
the order is not compared). Equal recipes added twice are encoded once.

`Ingredients.tagOf(palette, items, unobtainable)` finds the palette's item tag whose members are exactly a set of items,
to send an ingredient as one tag. Items the palette lacks and items the predicate calls unobtainable are left out on both
sides; the smallest matching tag wins, then the first by name; no match gives null.

## Errors and reports

Layers given to `Paletter.builder()` are startup configuration: a problem throws `PaletteException` from `build()`.
`Palette#extend(layer)` throws one too and changes nothing. Duplicate identifiers (blocks, items, voxel shapes) and
duplicate block runtime ids are rejected, across layers and within one. `PaletteException#version()`, `#layer()` and
`#identifier()` say where (each null when not applicable). A configuration wrong in itself (an unserved version, a
predicate that serves none) is an `IllegalArgumentException`.

`PaletteReport` lists what was adapted, replaced or dropped per version: each `PaletteReport.Entry` has a level, a
`code()` to filter by (constants of `PaletteReport` such as `ANCHOR_UNMATCHED`; later releases may add codes), a
`subject()` and a message for people. `Paletter.Builder#reports` receives the report of every compiled palette; the
default logs to the `System.Logger` `dev.opencollab.paletter` (warnings at `WARNING`, the rest at `DEBUG`).
`Paletter.Builder#failOn(predicate)` makes matching entries fatal. A report never changes (an extended palette has a new
one). `unknownBlocks()` and `unknownItems()` list the newest data's content the version lacks and no specific fallback
covers (a default fallback does not count; content behind a disabled experiment or removed with `removeItemTypes` is
included).
