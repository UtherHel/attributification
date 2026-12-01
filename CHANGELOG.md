### 2.1.0
- Mappings live in data packs: `data/<namespace>/attributification/mappings/<file>.json`. Ship them with a modpack, change them per world and apply them with `/reload`
- Fzzy Config is no longer needed: the log level is in `config/attributification.json` (Fabric) or `config/attributification-common.toml` (Forge, NeoForge)
- Upgrading from 2.0.x: `/attributification gui` finds the mappings of the old config file and converts them into the world's data pack when you ask
- `/attributification gui` (operators): every mapping file in one list, an editor for each mapping and a search over all attributes
- Minecraft 26.1, 26.2 and 26.3 support (Fabric and NeoForge)
- Minecraft 1.20.2 - 1.21.11 support (Fabric: every release from 1.20; NeoForge: 1.20.3 - 1.20.6,
  1.21.1 - 1.21.5 and 1.21.7 - 1.21.11)
- One codebase for all Minecraft versions and loaders (Stonecutter); 1.20.1 now uses the same
  mapping engine as 1.21.1 (wildcards, excludes)
- Architectury API is no longer required
- Fabric API 0.116.18 (1.21.1) / 0.92.12 (1.20.1), Fabric Loader 0.20.1 (0.16 or newer is required)
- Mapping editor: the server accepts editor requests only from operators (permission level 2)
- Clients use the server's mappings: the server sends them when a player joins and after every reload, so the HUD, the inventory and item tooltips show the same values as the server (before, a client of a dedicated server computed the unmapped values)
- Mistakes in mapping files are reported with the file and the mapping: an attribute ID with a typo, an unknown field (with a suggestion), an unknown `mode` or `operationConversion` (case and `_` no longer matter), a conversion that would divide by zero; such a mapping is skipped instead of half-working. Mappings for mods that are not installed are only counted, and one summary line tells how many mappings are active
- The default log level is WARNINGS, so these problems show; messages from attribute lookups that run every tick are logged once
- Large mapping files open and save in the editor (they travel compressed; before, a file of more than 32767 characters disconnected the editor's player); one too large even then is refused with a message instead
- Fix: rare crashes or wrong values in single player from a lookup cache shared by the server and the client thread
- Fix: Full Replacement removed the source attribute's item modifiers instead of moving them to the
  target, so neither attribute changed (#2)
- Fix (Fabric): equipment used the unconverted item modifiers; only tooltips were converted
- Fix: item modifiers were converted twice (value divided by the conversion equivalence two times)
- Fix: the target attribute's own modifiers were divided by the conversion equivalence as well; only
  modifiers that reach the target through the source attribute are converted now
- Fix: `debug.logLevel` was ignored, so every redirected attribute lookup and read was logged at
  INFO; info lines are written again only with `logLevel = ALL`
- Removed unused modifier tracking that grew with every modifier added to a target attribute
- Fix: tooltips of unidirectional mappings were not converted
- Fix: the mapping editor refuses file names that would leave the data pack folder
- Fix: loading an entity from a save could change its attribute base values
- Fix: converted modifiers could stay on the target attribute after the source modifier was removed
- Fix: setting the base value of a mapped source attribute (commands, other mods) now changes the target
- Fix: modifiers added to the source attribute through any of the add methods (permanent, transient, by other mods) are converted, not only some of them
- Fix: loops between mappings are always found and skipped, and the fallback target of a chained mapping is the right one
- Fix (Fabric): the client no longer removes the mod's resource pack from its options as incompatible
- Mapping editor: files and the world data pack have size limits, saved files must be valid mapping JSON, saves per player are rate limited, file contents are unpacked only after the permission check, and Windows reserved names (`con`, `nul`, ...) are refused
- Mapping editor: the server answers every open, save, delete and convert with the result or the reason it failed; a file that is too large or unreadable is refused instead of opening empty
- Mapping editor: asks before discarding or deleting, and checks the input like the server does (attribute IDs, numbers, equivalence 0); every `mode` / `operationConversion` spelling the loader accepts is kept, and an unknown one is kept and shown as an error
- Mapping editor: a file saved in a new namespace takes effect without `/reload`
- NeoForge: the network channel is optional and Forge accepts clients without the mod, so players without it can join
- The converter of 2.0.x mappings skips an entry with an invalid number (with a warning) instead of failing the whole file
- A mapping with equivalence 0 is now skipped with a warning (2.0.x accepted it when conversionEquivalence was set); the legacy converter fixes this automatically where it is safe
- Data pack `config.json` files apply in data pack order
- Building from source: `publishMods` is a dry run unless `-Ppublish.real=true` is given
- Russian translation

### 2.0.5
- Add `subtractValue` field for mappings
- Add base value conversion defaults for several mods
- Fix config deserialization during migration

### 2.0.4
- Add Lodestone and Obscure API → Iron's Spellbooks default mappings
- Fix full replacement mode to properly hide modifiers in tooltips

### 2.0.3
- Add Ars Nouveau and Goety → Iron's Spellbooks default mappings
- Fix `conversionEquivalence` fallback to use `equivalence` when set to 0
