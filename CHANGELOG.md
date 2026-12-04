# Changelog

## Unreleased

Breaking changes since `main`:

- `Paletter#latest()` is `Paletter#newest()`.
- `CreativeLayout#group(String)` and `CreativeEditor#group(String)` return `@Nullable` instead of `Optional`.
- `PaletteException`'s constructors are `@Internal`.
- Component vectors are Cloudburst's `Vector3f`; Paletter's own `Vec3` is gone.
- Behaviour values load by `BehaviourGroup` (`Paletter.Builder#behaviour(BehaviourGroup...)`); reading a key of a group
  that is not loaded throws.
- The item behaviour keys `ATTACK_DAMAGE`, `ARMOR_VALUE`, `TOUGHNESS`, `ENCHANT_VALUE`, `FURNACE_BURN_DURATION` and
  `FURNACE_XP_MULTIPLIER` are removed.
- `CustomBlock.Permutation` accepts `BlockTags` (sent as the permutation's own `blockTags`, as BDS does).

Added: `Paletter.Builder#onInvalidContent`, `Paletter.Builder#protocols`, `Paletter#bundledNewest()`,
`Palette#encode(BedrockItemVariant, int, BedrockBlockState)`, `BlockPlacerIcon`.
