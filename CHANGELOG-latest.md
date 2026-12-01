#### Changed
- Entities that have a mapping's source attribute but not its target (many mobs) now get the target attribute, in every mode except `onlyVisualChange`. Before, bonuses on such entities were not converted; now the mapping works on them too
- The new target starts from the source's base value in `bidirectional` and `unidirectional` (the source's value does not change) and from the target's own default in `fullReplacement`. Bonuses already on the source move to the target, and source values saved by 2.1.1 move to it when the world loads
- The created target is saved with the entity and exists on the client too, so other mods now see the target attribute on such entities
- If the target attribute is not registered (its mod is not installed), the source works as a plain attribute, as before
