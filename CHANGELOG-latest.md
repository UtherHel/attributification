#### Fixes
- Convert Old now finds the 2.0.x config file `config/attributification/attributification.toml`; before, it looked for a different file and converted nothing
- `fullReplacement` mode: bonuses added straight to the source attribute (accessories, effects, set bonuses, skills of other mods) now move to the target too
- `fullReplacement` mode: on an entity that has no target attribute, the source works as a plain attribute
