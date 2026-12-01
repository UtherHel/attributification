![Attributification](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/banner.webp)

<p align="center">
<a href="https://www.curseforge.com/minecraft/mc-mods/attributification"><img src="https://raw.githubusercontent.com/UtherHel/assets/main/buttons/curseforge.webp" alt="CurseForge" height="40"></a>
<a href="https://modrinth.com/mod/attributification"><img src="https://raw.githubusercontent.com/UtherHel/assets/main/buttons/modrinth.webp" alt="Modrinth" height="40"></a>
<a href="https://github.com/UtherHel/attributification"><img src="https://raw.githubusercontent.com/UtherHel/assets/main/buttons/github.webp" alt="GitHub" height="40"></a>
</p>

**Two mods, one Fire Spell Power.** Spell Power counts fire power in points, Iron's Spells in percent, and gear from each mod raises only its own number. Attributification maps an attribute of one mod onto the matching attribute of another: item bonuses move to the target attribute at the right scale, and the source attribute (the one being replaced) reports the converted value, so tooltips and formulas that read it keep working.

Minecraft 1.20 - 26.3: Fabric 1.20 - 26.3, Forge 1.20.1, NeoForge 1.20.4, 1.20.6, 1.21.1, 1.21.3 - 1.21.5, 1.21.8, 1.21.10, 1.21.11, 26.1.2, 26.2 and 26.3. NeoForge has no release build for 1.20.3, 1.20.5, 1.21.2, 1.21.7, 1.21.9, 26.1 and 26.1.1, so the mod does not support NeoForge there. Fabric also needs Fabric API.

| Loader | Minecraft | Minimum loader version |
|---|---|---|
| Fabric Loader | 1.20 - 1.20.1 | 0.16.10 |
| Fabric Loader | 1.20.2 - 1.20.6 | 0.16.0 |
| Fabric Loader | 1.21 - 1.21.1 | 0.16.5 |
| Fabric Loader | 1.21.2 - 1.21.3 | 0.16.8 |
| Fabric Loader | 1.21.4 | 0.16.9 |
| Fabric Loader | 1.21.5 | 0.16.10 |
| Fabric Loader | 1.21.6 - 1.21.8 | 0.16.13 |
| Fabric Loader | 1.21.9 - 1.21.10 | 0.17.0 |
| Fabric Loader | 1.21.11 | 0.17.3 |
| Fabric Loader | 26.1 - 26.2 | 0.18.4 |
| Fabric Loader | 26.3 | 0.19.3 |
| Forge | 1.20.1 | 47 |
| NeoForge | 1.20.4 | 20.4.167 |
| NeoForge | 1.20.6 | 20.6.115 |
| NeoForge | 1.21.1 | 21.1.215 |
| NeoForge | 1.21.3 | 21.3.56 |
| NeoForge | 1.21.4 | 21.4.121 |
| NeoForge | 1.21.5 | 21.5.74 |
| NeoForge | 1.21.8 | 21.8.9 |
| NeoForge | 1.21.10 | 21.10.63 |
| NeoForge | 1.21.11 | 21.11.42 |
| NeoForge | 26.1.2 | 26.1.2.71 |
| NeoForge | 26.2 | 26.2.0.57 |
| NeoForge | 26.3 | 26.3.0.76 |

Install it on the server and on every client (in single player, your game is both). A player without the mod can still join a server, but sees unconverted numbers in tooltips and the inventory and cannot open the editor.

![Features](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/title-features.webp)

- **Mappings are data-pack files,** so you can ship them with a modpack, change them per world and apply them with `/reload`.
- **Bonuses move at the right scale.** Spell Power's +6 Fire becomes +30% Fire Spell Power; a flat bonus can turn into a percentage.
- **Tooltips and formulas of the other mod keep working.**
- **Fallbacks:** list several targets, and the first one that is installed is used.
- **Wildcards:** `spell_power:*` maps every attribute of a mod, `exclude` leaves some out.
- **No double bonuses:** in `fullReplacement` mode the source attribute stays at its base value, so only the target's mod uses the bonus.
- **Same numbers on the client:** the server sends its mappings to every player on join and after each reload.
- **An editor in the game** for operators (permission level 2): `/attributification gui`. Saved changes apply at once.
- **Ready-made mappings** for Spell Power, Iron's Spells, Apothic Attributes, Obscure API, Turtleboi's Core Library, GTBC's SpellLib and Geomancy Plus, Ars Nouveau, Eidolon, Goety, Lodestone, Wizard's Reborn, Ranged Weapon API, More RPG Classes, Iter RPG and T.O Magic 'n Extras. A mapping for a mod you don't have does nothing.

![How to use](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/title-how-to-use.webp)

Install it next to the mods whose attributes overlap. The built-in mappings need no setup: a ring with Spell Power's Fire now raises Iron's Spells' Fire Spell Power.

To add a mapping, open `/attributification gui` and create a file there (it is saved in the world, in `<world>/datapacks/attributification_gui/`), or put a file into any data pack under `data/<namespace>/attributification/mappings/` and run `/reload`. For example, `data/mypack/attributification/mappings/earth.json`:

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

Boots with +6 Spell Power Earth now give +30% Geo Spell Power (6 / 20 = 0.3, added as a share of the base value), or Nature Spell Power when Geomancy Plus is not installed. Spell Power's Earth reads as Geo Spell Power × 3.

![Settings](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/title-settings.webp)

| Field | If left out | What it does |
| --- | --- | --- |
| `source` / `sources` | - | the attribute to replace, one ID or a list; `*` matches any part of the ID |
| `target` / `targets` | - | where the bonuses go, one ID or a list: the first installed one is used; a `*` here is filled with what the source's `*` matched (`spell_power:*` to `mymod:*_power`) |
| `exclude` | none | IDs (`*` allowed) that a wildcard source skips |
| `mode` | `bidirectional` | `bidirectional`: bonuses go to the target, the source reads as the target × `equivalence`; `unidirectional`: bonuses go to the target, the source reads as the target, unscaled; `onlyVisualChange`: only the name in tooltips changes, bonuses stay on the source; `fullReplacement`: bonuses go to the target, the source keeps its base value |
| `equivalence` | 1 | the source reads as the target's value times this; 0 is not allowed |
| `conversionEquivalence` | 0 (use `equivalence`) | bonuses that reach the source (from items, effects, other mods) are divided by it on their way to the target |
| `subtractValue` | 0 | taken off the target's value before `equivalence`, for attributes with different base values |
| `operationConversion` | `DEFAULT` | `DEFAULT` keeps the bonus as it is; `ADDITION_TO_MULTIPLY_BASE` or `ADDITION_TO_MULTIPLY_TOTAL` turn a flat bonus into a percentage of the base or the total value |
| `comment` | none | a note for people; the mod ignores it |

The built-in mappings are `data/attributification/attributification/mappings/defaults.json` in the mod: a data pack with a file of the same path replaces them, and `{"mappings": []}` in it turns them off.

**The editor** (`/attributification gui`, operators only) lists every mapping file. Files in the world's data pack can be edited and deleted (except files in subfolders); files from other data packs and from the mod are read-only. Override saves an editable copy into the world; the copy replaces the original. A save applies at once; if the editor asks for `/reload`, run it. Files larger than 1 MB cannot be opened in the editor. Saving can fail earlier, at a few hundred KB: the editor then says the file is too large. Split such files or edit them by hand. The mod itself loads files up to 8 MB.

**If a mapping does nothing,** look in the server log. Every mistake is reported with the file and the mapping: a typo in an attribute ID, an unknown field or mode, `equivalence` 0, a division by zero. Such a mapping is skipped. One summary line tells how many mappings are active and how many wait for mods that are not installed. If the command `/attributification gui` is unknown, you are not an operator (level 2). If it does not open the editor, install the mod on your client, in the same version as on the server.

The log level (`NONE`, `ERRORS`, `WARNINGS` by default, `ALL`) is `debug.logLevel` in `config/attributification.json` on Fabric, `config/attributification-common.toml` on Forge and NeoForge up to 26.2, and `config/attributification-local.toml` on NeoForge 26.3. A data pack can set it with `{"logLevel": "ALL"}` in `data/<namespace>/attributification/config.json`.

**Coming from 2.0?** Fzzy Config is no longer needed. Open `/attributification gui`: it finds the mappings of the old config file and converts them into the world's data pack when you press Convert Old. The old file is then renamed to `attributification.json5.converted`, so other worlds won't see it. To get the same mappings there, copy `datapacks/attributification_gui` from the converted world into the other world's folder. A 2.0 mapping with `equivalence` 0 is fixed where it is safe; otherwise it is skipped with a warning.

**Same idea, for effects:** [Effectification](https://modrinth.com/mod/effectification).

<!-- promo:start -->
<!-- More from UtherHel: promo cards of other mods go here, two per row, as in the other pages. -->
<!-- promo:end -->

![Support](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/title-support.webp)

Want your own server to play on with friends? BisectHosting gives you 25% off your first purchase through my link, and I get a small commission.

[![BisectHosting: 25% off your first purchase](https://raw.githubusercontent.com/UtherHel/assets/main/hosting/bisecthosting.gif)](https://url-shortener.curseforge.com/E6jmh)

![License](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/title-license.webp)

MIT License: free to use, modify, share and include in modpacks, as long as the copyright notice stays with it. See [LICENSE](https://github.com/UtherHel/attributification/blob/main/LICENSE).

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.

![Divider](https://raw.githubusercontent.com/UtherHel/attributification/main/docs/desc/divider.webp)
