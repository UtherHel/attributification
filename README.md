![Attributification](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/banner.webp)

<p align="center">
<a href="https://www.curseforge.com/minecraft/mc-mods/attributification"><img src="https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/button-curseforge.webp" alt="CurseForge" height="40"></a>
<a href="https://modrinth.com/mod/attributification"><img src="https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/button-modrinth.webp" alt="Modrinth" height="40"></a>
<a href="https://github.com/UtherHel/attributification"><img src="https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/button-github.webp" alt="GitHub" height="40"></a>
</p>

**Two mods, one Fire Spell Power.** Spell Power counts fire power in points, Iron's Spells in percent, and gear from each mod only raises its own number. Attributification maps an attribute of one mod onto the matching attribute of another: item bonuses move over at the right scale, and the old attribute keeps answering, so nothing that reads it breaks.

Minecraft 1.20 - 26.3: Fabric 1.20 - 26.3, Forge 1.20.1, NeoForge 1.20.3 - 1.20.6, 1.21.1 - 1.21.5 and 1.21.7 - 26.3. Install it on the server and on every client. Fabric needs Fabric API.

![Features](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/title-features.webp)

- **Mappings are data-pack files,** so you can ship them with a modpack, change them per world and apply them with `/reload`.
- **Bonuses move at the right scale.** Spell Power's +6 Fire becomes +30% Fire Spell Power; a flat bonus can turn into a percentage.
- **The old attribute still answers** with the new value, so tooltips and formulas of the other mod keep working.
- **Fallbacks:** list several targets, and the first one that is installed is used.
- **Wildcards:** `spell_power:*` maps a whole mod, `exclude` leaves some attributes out.
- **No double bonuses:** in `fullReplacement` mode every item bonus goes to the target only.
- **Same numbers on the client:** the server sends its mappings to every player.
- **An editor in the game** for operators: `/attributification gui`.
- **Ready-made mappings** for Spell Power, Iron's Spells, Apothic Attributes, Obscure API, GTBC's SpellLib, Ars Nouveau, Eidolon, Goety, Lodestone, Wizard's Reborn, Ranged Weapon API, More RPG Classes and Iter RPG. A mapping for a mod you don't have does nothing.

![How to use](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/title-how-to-use.webp)

Install it next to the mods whose attributes overlap. The built-in mappings work on their own: a ring with Spell Power's Fire now raises Iron's Spells' Fire Spell Power.

To add a mapping, use `/attributification gui` (your files go into a data pack of the world) or put a file into any data pack, for example `data/mypack/attributification/mappings/earth.json`:

```json
{
  "mappings": [
    {
      "source": "spell_power:earth",
      "targets": ["gtbcs_geomancy_plus:geo_spell_power", "irons_spellbooks:nature_spell_power"],
      "equivalence": 3.0,
      "conversionEquivalence": 20.0,
      "operationConversion": "ADDITION_TO_MULTIPLY_BASE"
    }
  ]
}
```

Boots with +6 Spell Power Earth now give +30% Geo Spell Power (6 / 20), or Nature Spell Power when Geomancy Plus is not installed. The player's Earth reads as that value times 3.

![Settings](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/title-settings.webp)

| Field | If left out | What it does |
| --- | --- | --- |
| `source` / `sources` | - | the attribute to replace; `*` matches any part of the ID |
| `target` / `targets` | - | where the bonuses go; with several, the first installed one |
| `exclude` | none | IDs the wildcard skips |
| `mode` | `bidirectional` | `bidirectional`: the source reads as target x `equivalence`; `unidirectional`: the source reads as the target, unscaled; `onlyVisualChange`: only the name in tooltips changes; `fullReplacement`: the source keeps its base value, all bonuses go to the target |
| `conversionEquivalence` | 0 (use `equivalence`) | item bonuses are divided by it on their way to the target |
| `equivalence` | 1 | the source reads as the target's value times this |
| `subtractValue` | 0 | taken off the target's value before `equivalence` |
| `operationConversion` | `DEFAULT` | `ADDITION_TO_MULTIPLY_BASE` or `ADDITION_TO_MULTIPLY_TOTAL` turn flat bonuses into percentages |

The built-in mappings are `data/attributification/attributification/mappings/defaults.json` in the mod: a data pack with a file of the same path replaces it.

**Mistakes are reported in the log** with the file and the mapping: a typo in an attribute ID, an unknown field or mode, a division by zero. One summary line tells how many mappings are active. The log level (`NONE`, `ERRORS`, `WARNINGS` by default, `ALL`) is `debug.logLevel` in `config/attributification.json` on Fabric and `config/attributification-common.toml` on Forge and NeoForge.

**Coming from 2.0?** Open `/attributification gui`: it finds the mappings of the old config file and converts them into a data pack when you ask.

**Same idea, for effects:** [Effectification](https://modrinth.com/mod/effectification).

<!-- promo:start -->
<!-- More from UtherHel: promo cards of other mods go here, two per row, as in the other pages. -->
<!-- promo:end -->

![Support](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/title-support.webp)

Want your own server to play on with friends? BisectHosting runs Minecraft servers, and renting one through my link supports my mods: I get a small commission.

[![BisectHosting: recommended by UtherHel](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/bisecthosting-banner.webp)](https://url-shortener.curseforge.com/E6jmh)

![License](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/title-license.webp)

MIT License: free to use, modify, share and include in modpacks, as long as the copyright notice stays with it. See [LICENSE](https://github.com/UtherHel/attributification/blob/main/LICENSE).

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.

![Divider](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/divider.webp)
