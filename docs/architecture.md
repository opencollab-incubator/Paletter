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
- Custom blocks are numbered by identifier, descending ([wire-notes.md](wire-notes.md#creative-inventory-order)).

No static map holds custom keys: a client can send any identifier, so nothing may grow per identifier.

## Bundled data

`paletter/src/main/resources/paletter/`: `versions.txt`, one gzipped NBT file per version (format in
`internal.data.PaletteDataCodec`), `properties.nbt` (component data stored once with its version range), the generated
`builds.txt` and the hand-written `renames.txt`; `PaletteDataSource#bundled()` reads them. Block states, voxel shapes and
behaviour values are generated classes (`internal.vanilla.blocks`, `internal.vanilla.shapes`,
`internal.behaviour.vanilla`), not data.

## Wire-only components

Wire fields without an add-on JSON source are hand-written final classes implementing the sealed `WireOnlyItemComponent`
or `WireOnlyBlockComponent` ([api.md](api.md#evolution)), encoded by `internal.component.WireOnlyWire`. To add one: write
the class, add it to `permits`, add a case to `WireOnlyWire` and a test to `WireOnlyComponentTest`.

## Recipes

- **A new Bedrock version:** [updating.md](updating.md).
- **Adding or fixing a component:** [updating.md](updating.md#d-a-new-or-changed-component).
- **Adding a layer feature:** add the builder method, accessor, Javadoc and `@since` to `PaletteLayer` (or
  `Paletter.Builder` for a policy), apply it in the matching `PaletteCompiler` stage, record changes in `PaletteReport`,
  and test it against every bundled version next to `LayerTest` and `CustomContentTest`.
