package dev.utherhel.attributification.selftest;

import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.AttributeUnifier;
import dev.utherhel.attributification.attribute.CompiledMapping;
import dev.utherhel.attributification.attribute.MappingCompiler;
import dev.utherhel.attributification.config.AttributeMappingEntry;
import dev.utherhel.attributification.config.AttributificationConfig;
import dev.utherhel.attributification.config.LogLevel;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Server scenes of Attributification, on the mappings of the test datapack (dev/modtest.toml, files_server): one
 * mapping per mode, run against a real zombie's attribute map, plus a cycle that must be dropped and a /reload.
 *
 * <pre>
 * luck                 -> armor_toughness  unidirectional
 * attack_knockback     -> follow_range     bidirectional, equivalence 0.5, subtract 10, conversionEquivalence 4
 * spawn_reinforcements -> movement_speed   bidirectional, ADDITION_TO_MULTIPLY_BASE
 * armor                -> max_health       fullReplacement
 * knockback_resistance -> max_health       onlyVisualChange
 * attack_damage        <-> attack_speed    a cycle: both dropped
 * </pre>
 *
 * The scenes after "reload" check regressions on a zombie of their own (each scene summons a fresh one) and the
 * mapping compiler on made-up IDs; they assert the correct behaviour, so they fail while the bug is still there:
 * "diamond" (a diamond of mappings is not a cycle), "persistence" (H1: loading saved attributes must not overwrite
 * the target's base), "update_modifier" (H4: addOrUpdateTransientModifier on a source is converted) and
 * "source_base" (H3: setBaseValue through getAttribute(source) reads back as the source's base).
 */
final class Scenarios {
    private static final String ZOMBIE = "mt_attr_zombie";
    private static final String ZOMBIE_R = "mt_attr_zombie_r";
    private static final String ZOMBIE_FR = "mt_attr_zombie_fr";
    private static final String ZOMBIE_M = "mt_attr_zombie_m";
    private static final String ZOMBIE_C = "mt_attr_zombie_c";
    /** The target of the missing_target mappings: an id no mod registers, so no target can be created. */
    private static final String UNREGISTERED = "mt_missing:no_such_attribute";
    /** The target of the create_target mappings: registered, and a zombie has none. */
    private static final String FLYING_SPEED = TestCompat.id(TestCompat.attr(Attributes.FLYING_SPEED));

    /** max_health of the full_replacement_direct zombie before any armor modifier was added. */
    private static double fullReplacementHealth;

    private Scenarios() {
    }

    static void server(Script<MinecraftServer> s) {
        if (s.scene("mappings")) {
            s.check("datapack_loaded", srv -> {
                AttributeUnifier u = Attributifaction.getAttributeUnifier();
                if (u == null) return "no attribute unifier";
                return u.shouldUnify(TestCompat.id(TestCompat.attr(Attributes.LUCK))) ? null
                    : "the test mapping for " + TestCompat.id(TestCompat.attr(Attributes.LUCK)) + " is not loaded";
            }).check("cycle_dropped", srv -> {
                AttributeUnifier u = Attributifaction.getAttributeUnifier();
                String dmg = TestCompat.id(TestCompat.attr(Attributes.ATTACK_DAMAGE));
                String spd = TestCompat.id(TestCompat.attr(Attributes.ATTACK_SPEED));
                return !u.shouldUnify(dmg) && !u.shouldUnify(spd) ? null
                    : "attack_damage <-> attack_speed still unified: " + dmg + "=" + u.shouldUnify(dmg) + ", " + spd + "="
                    + u.shouldUnify(spd);
            });
        }
        if (s.scene("file_names")) {
            s.check("editor_ids_stay_in_the_pack", srv -> {
                for (String bad : new String[] {"../x.json", "./x.json", "a/../x.json", "ns./x.json", "a/b/x.json", "../../x"}) {
                    if (dev.utherhel.attributification.gui.MappingFileNames.toValidId(bad) != null) return "accepted " + bad;
                }
                String ok = dev.utherhel.attributification.gui.MappingFileNames.toValidId("my.pack/my_file.json");
                return "my.pack/my_file.json".equals(ok) ? null : "refused my.pack/my_file.json: " + ok;
            });
        }
        if (s.scene("modes")) {
            s.run(srv -> {
                Probe.cmd(srv, "kill @e[type=!minecraft:player]",
                    "summon minecraft:zombie 0 -60 4 {NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"" + ZOMBIE + "\"]}");
                LivingEntity z = Probe.living(srv, ZOMBIE);
                z.getAttribute(Attributes.ARMOR_TOUGHNESS).setBaseValue(7);
                z.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(30);
                z.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.2);
                z.getAttribute(Attributes.ARMOR).setBaseValue(2);
                z.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0.3);
            })
                .check("unidirectional_value", srv ->
                    near("luck (reads armor_toughness)", zombie(srv).getAttributeValue(Attributes.LUCK), 7))
                .check("unidirectional_keeps_instance", srv ->
                    zombie(srv).getAttribute(Attributes.LUCK) != zombie(srv).getAttribute(Attributes.ARMOR_TOUGHNESS) ? null
                        : "a unidirectional source lookup returned the target's attribute instance")
                .check("bidirectional_value", srv ->
                    near("attack_knockback = (follow_range 30 - 10) x 0.5", zombie(srv).getAttributeValue(Attributes.ATTACK_KNOCKBACK), 10))
                .check("bidirectional_shares_instance", srv ->
                    zombie(srv).getAttribute(Attributes.ATTACK_KNOCKBACK) == zombie(srv).getAttribute(Attributes.FOLLOW_RANGE) ? null
                        : "attack_knockback lookups do not return the follow_range instance")
                .check("modifier_converted", srv -> {
                    zombie(srv).getAttribute(Attributes.ATTACK_KNOCKBACK).addTransientModifier(TestCompat.modifier("kb", 8, false));
                    String r = near("follow_range after +8 attack_knockback (/4)", zombie(srv).getAttributeValue(Attributes.FOLLOW_RANGE), 32);
                    return r != null ? r : near("attack_knockback after the modifier", zombie(srv).getAttributeValue(Attributes.ATTACK_KNOCKBACK), 11);
                })
                .check("operation_converted", srv -> {
                    zombie(srv).getAttribute(Attributes.SPAWN_REINFORCEMENTS_CHANCE).addTransientModifier(TestCompat.modifier("sr", 0.5, false));
                    return near("movement_speed after +0.5 spawn_reinforcements as multiply-base", zombie(srv).getAttributeValue(Attributes.MOVEMENT_SPEED), 0.3);
                })
                .check("target_modifier_not_converted", srv -> {
                    zombie(srv).getAttribute(Attributes.FOLLOW_RANGE).addTransientModifier(TestCompat.modifier("fr", 4, false));
                    return near("follow_range after +4 on itself", zombie(srv).getAttributeValue(Attributes.FOLLOW_RANGE), 36);
                })
                .check("full_replacement_frozen", srv -> {
                    zombie(srv).getAttribute(Attributes.ARMOR).addTransientModifier(TestCompat.modifier("ar", 5, false));
                    return near("armor (frozen at its base 2, +5 modifier ignored)", zombie(srv).getAttributeValue(Attributes.ARMOR), 2);
                })
                .check("visual_only_value", srv ->
                    near("knockback_resistance (onlyVisualChange keeps its value)", zombie(srv).getAttributeValue(Attributes.KNOCKBACK_RESISTANCE), 0.3))
                .check("visual_only_name", srv -> sameName("knockback_resistance", "max_health",
                    TestCompat.attr(Attributes.KNOCKBACK_RESISTANCE).getDescriptionId(), TestCompat.attr(Attributes.MAX_HEALTH).getDescriptionId()))
                .check("source_named_after_target", srv -> sameName("luck", "armor_toughness",
                    TestCompat.attr(Attributes.LUCK).getDescriptionId(), TestCompat.attr(Attributes.ARMOR_TOUGHNESS).getDescriptionId()))
                .check("unmapped_untouched", srv ->
                    near("attack_damage (cycle dropped: vanilla 3)", zombie(srv).getAttributeValue(Attributes.ATTACK_DAMAGE), 3));
        }
        if (s.scene("reload")) {
            s.run(srv -> Probe.cmd(srv, "reload"))
                .waitTicks(20)
                .eventually("mappings_survive_reload", 20 * 30, srv -> {
                    AttributeUnifier u = Attributifaction.getAttributeUnifier();
                    if (u == null || !u.shouldUnify(TestCompat.id(TestCompat.attr(Attributes.LUCK)))) return "no luck mapping after /reload";
                    return near("luck after /reload", zombie(srv).getAttributeValue(Attributes.LUCK), 7);
                })
                .run(srv -> Probe.cmd(srv, "kill @e[type=!minecraft:player]"));
        }
        if (s.scene("diamond")) {
            // a -> b (or c), b -> d, c -> d, d -> e: two paths meet in d, but nothing loops, so every mapping stays.
            // Every input order is tried: a walk that keeps the nodes of a finished branch on its path sees a "cycle".
            s.check("diamond_kept", srv -> {
                List<CompiledMapping> raw = List.of(
                    scaled("mt_diamond:a", "mt_diamond:b", "mt_diamond:c"),
                    scaled("mt_diamond:b", "mt_diamond:d"),
                    scaled("mt_diamond:c", "mt_diamond:d"),
                    scaled("mt_diamond:d", "mt_diamond:e"));
                List<String> known = List.of("mt_diamond:a", "mt_diamond:b", "mt_diamond:c", "mt_diamond:d", "mt_diamond:e");
                for (List<CompiledMapping> order : permutations(raw)) {
                    List<String> log = new ArrayList<>();
                    Set<String> kept = new HashSet<>();
                    for (CompiledMapping m : MappingCompiler.compile(order, known, log::add)) kept.add(m.primarySource());
                    for (CompiledMapping m : raw) {
                        if (!kept.contains(m.primarySource())) {
                            List<String> sources = new ArrayList<>();
                            for (CompiledMapping o : order) sources.add(o.primarySource());
                            return "input order " + sources + ": " + m.primarySource() + " was dropped (kept " + kept
                                + "); compiler log: " + log;
                        }
                    }
                }
                return null;
            });
        }
        if (s.scene("persistence")) {
            // H1: a saved entity may hold the source attribute (saved before the mapping existed, or by another mod);
            // loading it must not write the source's saved base into the target
            fresh(s)
                .run(srv -> Probe.cmd(srv, "data merge entity @e[tag=" + ZOMBIE_R + ",limit=1] {Air:299s}"))
                .waitTicks(1)
                .check("save_load_keeps_target_base", srv -> targetBase(srv, "after a save/load round trip"))
                .run(srv -> Probe.cmd(srv, "data merge entity @e[tag=" + ZOMBIE_R + ",limit=1] {"
                    + TestCompat.attributesNbt(TestCompat.id(TestCompat.attr(Attributes.ATTACK_KNOCKBACK)), 3) + "}"))
                .waitTicks(1)
                .check("saved_source_keeps_target_base", srv -> targetBase(srv, "after loading a saved attack_knockback base 3"))
                .check("saved_source_reads_from_target", srv ->
                    near("attack_knockback = (follow_range 30 - 10) x 0.5 after the load", regression(srv).getAttributeValue(Attributes.ATTACK_KNOCKBACK), 10));
        }
        if (s.scene("update_modifier")) {
            // H4: addOrUpdateTransientModifier on the source must convert like addTransientModifier (+8 / 4 = +2),
            // and a second call with the same id replaces the modifier instead of adding to it (+12 / 4 = +3)
            fresh(s)
                .check("add_or_update_converted", srv -> {
                    TestCompat.addOrUpdateTransient(regression(srv).getAttribute(Attributes.ATTACK_KNOCKBACK), TestCompat.modifier("kb_update", 8, false));
                    return near("follow_range after addOrUpdate +8 attack_knockback (/4)", regression(srv).getAttributeValue(Attributes.FOLLOW_RANGE), 32);
                })
                .check("add_or_update_replaces", srv -> {
                    TestCompat.addOrUpdateTransient(regression(srv).getAttribute(Attributes.ATTACK_KNOCKBACK), TestCompat.modifier("kb_update", 12, false));
                    return near("follow_range after addOrUpdate +12 with the same id", regression(srv).getAttributeValue(Attributes.FOLLOW_RANGE), 33);
                });
        }
        if (s.scene("source_base")) {
            // H3: getAttribute(source).setBaseValue(14) must leave the source reading a base of 14: the target's base
            // becomes 14 / 0.5 + 10 = 38, not 14
            fresh(s)
                .run(srv -> regression(srv).getAttribute(Attributes.ATTACK_KNOCKBACK).setBaseValue(14))
                .check("source_base_round_trip", srv -> {
                    LivingEntity z = regression(srv);
                    String r = near("attack_knockback base after setBaseValue(14) on it", z.getAttributeBaseValue(Attributes.ATTACK_KNOCKBACK), 14);
                    return r == null ? null : r + " (follow_range base " + z.getAttributeBaseValue(Attributes.FOLLOW_RANGE) + ", expected 38)";
                })
                .check("source_value_round_trip", srv ->
                    near("attack_knockback value after setBaseValue(14) on it", regression(srv).getAttributeValue(Attributes.ATTACK_KNOCKBACK), 14))
                .run(srv -> Probe.cmd(srv, "kill @e[tag=" + ZOMBIE_R + "]"));
        }
        LegacyTomlScene.server(s);
        fullReplacementDirect(s);
        missingTarget(s);
        createTarget(s);
    }

    /**
     * fullReplacement (armor -> max_health, conversion 1): a modifier added straight to the source instance, as
     * accessories, effects and other mods do, must reach the target converted (+6 armor = +6 max_health) while
     * armor stays at its base, and removing it from the source must take it off the target again.
     */
    static void fullReplacementDirect(Script<MinecraftServer> s) {
        if (!s.scene("full_replacement_direct")) return;
        s.run(srv -> {
            Probe.cmd(srv, "kill @e[tag=" + ZOMBIE_FR + "]",
                "summon minecraft:zombie 4 -60 4 {NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"" + ZOMBIE_FR + "\"]}");
            LivingEntity z = Probe.living(srv, ZOMBIE_FR);
            z.getAttribute(Attributes.ARMOR).setBaseValue(2);
            fullReplacementHealth = z.getAttributeValue(Attributes.MAX_HEALTH);
        })
            .check("direct_modifier_moves_to_target", srv -> {
                LivingEntity z = Probe.living(srv, ZOMBIE_FR);
                z.getAttribute(Attributes.ARMOR).addTransientModifier(TestCompat.modifier("fr_direct", 6, false));
                String r = near("max_health after +6 armor added on the armor instance", z.getAttributeValue(Attributes.MAX_HEALTH),
                    fullReplacementHealth + 6);
                if (r != null) return r;
                r = near("armor value (frozen at its base 2)", z.getAttributeValue(Attributes.ARMOR), 2);
                if (r != null) return r;
                r = near("armor instance value (the modifier is not on it)", z.getAttribute(Attributes.ARMOR).getValue(), 2);
                return r != null ? r : near("armor base", z.getAttributeBaseValue(Attributes.ARMOR), 2);
            })
            .check("direct_modifier_readd_replaces", srv -> {
                LivingEntity z = Probe.living(srv, ZOMBIE_FR);
                z.getAttribute(Attributes.ARMOR).addTransientModifier(TestCompat.modifier("fr_direct", 8, false));
                return near("max_health after re-adding the armor modifier as +8", z.getAttributeValue(Attributes.MAX_HEALTH),
                    fullReplacementHealth + 8);
            })
            .check("direct_modifier_removed_from_target", srv -> {
                LivingEntity z = Probe.living(srv, ZOMBIE_FR);
                TestCompat.removeModifier(z.getAttribute(Attributes.ARMOR), TestCompat.modifier("fr_direct", 8, false));
                String r = near("max_health after removing the armor modifier", z.getAttributeValue(Attributes.MAX_HEALTH), fullReplacementHealth);
                return r != null ? r : near("armor after the removal", z.getAttributeValue(Attributes.ARMOR), 2);
            })
            .run(srv -> Probe.cmd(srv, "kill @e[tag=" + ZOMBIE_FR + "]"));
    }

    static void player(Script<MinecraftServer> s) {
        if (s.scene("player")) {
            s.run(srv -> {
                ServerPlayer p = SelfTest.player(srv);
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            }).waitTicks(10)
                .check("player_luck_reads_toughness", srv ->
                    near("player luck with a diamond chestplate (toughness 2)", SelfTest.player(srv).getAttributeValue(Attributes.LUCK), 2));
        }
        fullReplacementItem(s);
    }

    /**
     * Issue #1 ("Can't find attribute"), the fallback kept from 2.1.1: a mapping whose target cannot be created on
     * the entity (here it is not registered at all) leaves the source a plain attribute. Reading the source must not
     * throw and must give the source's own value. The test datapack has no such mapping, so each check publishes one
     * on top of the loaded mappings and restores them before it returns ({@link #withExtraMapping}):
     * attack_damage -> mt_missing:no_such_attribute. A zombie has attack_damage (its datapack mapping is a dropped
     * cycle, so it is free) in every version 1.20.1 - 26.x. Base 5 + a +2 modifier: the source reads 7, base 5.
     * A target that is registered but missing on the entity is created instead ({@link #createTarget}).
     */
    static void missingTarget(Script<MinecraftServer> s) {
        if (s.scene("missing_target")) {
            s.run(srv -> {
                Probe.cmd(srv, "kill @e[tag=" + ZOMBIE_M + "]",
                    "summon minecraft:zombie 4 -60 4 {NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"" + ZOMBIE_M + "\"]}");
                LivingEntity z = Probe.living(srv, ZOMBIE_M);
                z.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(5);
                z.getAttribute(Attributes.ATTACK_DAMAGE).addTransientModifier(TestCompat.modifier("mt_missing", 2, false));
            })
                .check("own_value_before", srv -> missingTargetOwn(srv, "before the mapping"))
                .check("bidirectional_reads_own", srv -> missingTargetReads(srv, "bidirectional"))
                .check("unidirectional_reads_own", srv -> missingTargetReads(srv, "unidirectional"))
                .check("full_replacement_reads_own", srv -> missingTargetReads(srv, "fullReplacement"))
                .check("mappings_restored", srv -> {
                    AttributeUnifier u = Attributifaction.getAttributeUnifier();
                    String source = TestCompat.id(TestCompat.attr(Attributes.ATTACK_DAMAGE));
                    if (u == null || u.shouldUnify(source)) return "the scene's mapping of " + source + " is still published";
                    if (!u.shouldUnify(TestCompat.id(TestCompat.attr(Attributes.LUCK)))) return "the datapack's luck mapping is gone";
                    return missingTargetOwn(srv, "after the mappings were restored");
                })
                .run(srv -> Probe.cmd(srv, "kill @e[tag=" + ZOMBIE_M + "]"));
        }
    }

    /** null while the missing_target zombie's attack_damage reads its own base 5 and value 5 + 2. */
    static String missingTargetOwn(MinecraftServer srv, String when) {
        LivingEntity z = Probe.living(srv, ZOMBIE_M);
        String r = near("attack_damage base " + when, z.getAttributeBaseValue(Attributes.ATTACK_DAMAGE), 5);
        return r != null ? r : near("attack_damage value " + when + " (5 + 2)", z.getAttributeValue(Attributes.ATTACK_DAMAGE), 7);
    }

    /** Reads the source of attack_damage -> an unregistered attribute (in this mode) on the missing_target zombie. */
    static String missingTargetReads(MinecraftServer srv, String mode) {
        String source = TestCompat.id(TestCompat.attr(Attributes.ATTACK_DAMAGE));
        String target = UNREGISTERED;
        CompiledMapping m = new CompiledMapping(List.of(source), List.of(target), List.of(), 1.0, 0.0, mode, 0.0, "DEFAULT");
        return withExtraMapping(m.toEntry(), () -> {
            // The mapping must be in force (not merely ignored): the source is unified, it has a mapping, and
            // no target can be created, so the 2.1.1 fallback is what keeps it a plain attribute
            AttributeUnifier u = Attributifaction.getAttributeUnifier();
            if (u == null || !u.shouldUnify(source)) return mode + ": the scene's mapping of " + source + " is not published";
            dev.utherhel.attributification.util.AttributeRedirects.Decision d =
                dev.utherhel.attributification.util.AttributeRedirects.decision(Attributes.ATTACK_DAMAGE);
            if (d.mapping() == null) return mode + ": " + source + " has no mapping decision";
            if (d.creates() || d.target() != null) return mode + ": " + source + " resolved a target for " + target;
            LivingEntity z = Probe.living(srv, ZOMBIE_M);
            if (!z.getAttributes().hasAttribute(Attributes.ATTACK_DAMAGE)) return mode + ": hasAttribute(" + source + ") is false";
            if (z.getAttribute(Attributes.ATTACK_DAMAGE) == null) return mode + ": getAttribute(" + source + ") is null";
            double value;
            double base;
            try {
                value = z.getAttributeValue(Attributes.ATTACK_DAMAGE);
                base = z.getAttributeBaseValue(Attributes.ATTACK_DAMAGE);
            } catch (RuntimeException e) {
                return mode + ": reading " + source + " with no " + target + " threw " + e;
            }
            String r = near(mode + ": " + source + " value with no " + target + " (own 5 + 2)", value, 7);
            return r != null ? r : near(mode + ": " + source + " base with no " + target + " (own 5)", base, 5);
        });
    }

    /**
     * 2.1.2: an entity that has the source of a mapping but not its (registered) target gets the target, created
     * on the first lookup of either; one without the source gets nothing, and onlyVisualChange creates nothing.
     * Each check publishes attack_damage -> flying_speed on top of the loaded mappings ({@link #withExtraMapping};
     * equivalence 0.5, subtract 10, conversionEquivalence 0 = the equivalence) on a fresh zombie with attack_damage
     * base 5 and no flying_speed (in every version 1.20.1 - 26.x). The source must keep reading 5: bidirectional
     * creates the target with base 5 / 0.5 + 10 = 20, unidirectional (reads the target as it is) with base 5,
     * fullReplacement (the source stays at its own base) with the target's default base. A +2 source modifier goes
     * to the target as +2 / 0.5 = +4.
     */
    static void createTarget(Script<MinecraftServer> s) {
        if (!s.scene("create_target")) return;
        s.check("bidirectional_creates_target", srv -> createdTarget(srv, "bidirectional", 20))
            .check("unidirectional_creates_target", srv -> createdTarget(srv, "unidirectional", 5))
            .check("full_replacement_creates_target", srv -> createdTarget(srv, "fullReplacement", flyingSpeedDefault()))
            .check("bidirectional_modifier_to_created", srv -> createdTargetModifier(srv, "bidirectional", 24, 7))
            .check("full_replacement_modifier_to_created", srv -> createdTargetModifier(srv, "fullReplacement", flyingSpeedDefault() + 4, 5))
            .check("created_target_save_load", srv -> {
                LivingEntity z = createZombie(srv, "");
                return withExtraMapping(createMapping("bidirectional"), () -> {
                    if (!z.getAttributes().hasAttribute(Attributes.FLYING_SPEED)) return "flying_speed was not created";
                    net.minecraft.world.entity.ai.attributes.AttributeInstance t = z.getAttribute(Attributes.FLYING_SPEED);
                    t.setBaseValue(26);
                    t.addPermanentModifier(TestCompat.modifier("ct_perm", 3, false));
                    Probe.cmd(srv, "data merge entity @e[tag=" + ZOMBIE_C + ",limit=1] {Air:299s}");
                    LivingEntity again = Probe.living(srv, ZOMBIE_C);
                    String r = near("flying_speed base after a save/load round trip", again.getAttributeBaseValue(Attributes.FLYING_SPEED), 26);
                    if (r != null) return r;
                    r = near("flying_speed value (26 + its permanent +3) after the round trip", again.getAttributeValue(Attributes.FLYING_SPEED), 29);
                    return r != null ? r : near("attack_damage = (29 - 10) x 0.5 after the round trip",
                        again.getAttributeValue(Attributes.ATTACK_DAMAGE), 9.5);
                });
            })
            .check("saved_target_loads_into_created", srv -> withExtraMapping(createMapping("bidirectional"), () -> {
                // a fresh entity loading a saved flying_speed: the target must exist before its record is read
                LivingEntity z = createZombie(srv, "," + TestCompat.attributesNbt(FLYING_SPEED, 26));
                if (!z.getAttributes().hasAttribute(Attributes.FLYING_SPEED)) return "the summoned zombie has no flying_speed";
                String r = near("flying_speed base loaded from the summon NBT", z.getAttributeBaseValue(Attributes.FLYING_SPEED), 26);
                return r != null ? r : near("attack_damage = (26 - 10) x 0.5 after the load", z.getAttributeValue(Attributes.ATTACK_DAMAGE), 8);
            }))
            .check("existing_modifiers_move_to_created", srv -> {
                // modifiers already on the source (added before the mapping, e.g. before a /reload) move to the
                // created target, converted: base 20 + (2 + 1) / 0.5 = 26, the source still reads (26 - 10) x 0.5 = 8
                LivingEntity z = createZombie(srv, "");
                z.getAttribute(Attributes.ATTACK_DAMAGE).addTransientModifier(TestCompat.modifier("ct_old_t", 2, false));
                z.getAttribute(Attributes.ATTACK_DAMAGE).addPermanentModifier(TestCompat.modifier("ct_old_p", 1, false));
                return withExtraMapping(createMapping("bidirectional"), () -> {
                    String r = near("attack_damage (5 + 2 + 1) when flying_speed is created", z.getAttributeValue(Attributes.ATTACK_DAMAGE), 8);
                    if (r != null) return r;
                    if (!z.getAttributes().hasAttribute(Attributes.FLYING_SPEED)) return "no flying_speed after reading attack_damage";
                    r = near("created flying_speed with the moved modifiers (20 + 3 / 0.5)", z.getAttributeValue(Attributes.FLYING_SPEED), 26);
                    return r != null ? r : near("attack_damage after the move", z.getAttributeValue(Attributes.ATTACK_DAMAGE), 8);
                });
            })
            .check("target_lookup_creates_target", srv -> {
                LivingEntity z = createZombie(srv, "");
                return withExtraMapping(createMapping("bidirectional"), () -> {
                    // the target is looked up first, the source never
                    if (z.getAttribute(Attributes.FLYING_SPEED) == null) return "getAttribute(flying_speed) did not create it";
                    return near("flying_speed base created on its own lookup (5 / 0.5 + 10)", z.getAttributeBaseValue(Attributes.FLYING_SPEED), 20);
                });
            })
            .check("created_target_loads_into_fresh_map", srv -> {
                LivingEntity z = createZombie(srv, "");
                return withExtraMapping(createMapping("bidirectional"), () -> {
                    net.minecraft.world.entity.ai.attributes.AttributeInstance t = z.getAttribute(Attributes.FLYING_SPEED);
                    if (t == null) return "flying_speed was not created";
                    t.setBaseValue(26);
                    t.addPermanentModifier(TestCompat.modifier("ct_fresh", 3, false));
                    Object saved = saveMap(z.getAttributes());
                    net.minecraft.world.entity.ai.attributes.AttributeMap fresh = freshMap(z);
                    loadMap(fresh, saved);
                    String r = near("flying_speed base in a fresh map", fresh.getBaseValue(Attributes.FLYING_SPEED), 26);
                    if (r != null) return r;
                    r = near("flying_speed in a fresh map (26 + its permanent +3)", fresh.getValue(Attributes.FLYING_SPEED), 29);
                    return r != null ? r : near("attack_damage in a fresh map ((29 - 10) x 0.5)", fresh.getValue(Attributes.ATTACK_DAMAGE), 9.5);
                });
            })
            .check("old_save_migrates_to_created", srv -> {
                // saved by 2.1.1 or before the mapping: only the source's record (base 6, permanent +2), no target
                LivingEntity z = createZombie(srv, "");
                net.minecraft.world.entity.ai.attributes.AttributeMap old = freshMap(z);
                old.getInstance(Attributes.ATTACK_DAMAGE).setBaseValue(6);
                old.getInstance(Attributes.ATTACK_DAMAGE).addPermanentModifier(TestCompat.modifier("ct_legacy", 2, false));
                Object saved = saveMap(old);
                return withExtraMapping(createMapping("bidirectional"), () -> {
                    net.minecraft.world.entity.ai.attributes.AttributeMap fresh = freshMap(z);
                    loadMap(fresh, saved);
                    String r = near("migrated flying_speed base (6 / 0.5 + 10)", fresh.getBaseValue(Attributes.FLYING_SPEED), 22);
                    if (r != null) return r;
                    r = near("migrated flying_speed (22 + 2 / 0.5)", fresh.getValue(Attributes.FLYING_SPEED), 26);
                    return r != null ? r : near("attack_damage after the migration (6 + 2)", fresh.getValue(Attributes.ATTACK_DAMAGE), 8);
                });
            })
            .check("no_source_no_target", srv -> {
                LivingEntity z = createZombie(srv, "");
                if (z.getAttributes().hasAttribute(Attributes.LUCK)) return "the zombie has luck; the check needs a source it lacks";
                String source = TestCompat.id(TestCompat.attr(Attributes.LUCK));
                CompiledMapping m = new CompiledMapping(List.of(source), List.of(FLYING_SPEED), List.of(), 0.5, 0.0, "bidirectional", 10.0, "DEFAULT");
                return withExtraMapping(m.toEntry(), () -> {
                    z.getAttributes().hasAttribute(Attributes.LUCK);
                    z.getAttribute(Attributes.LUCK);
                    if (z.getAttributes().hasAttribute(Attributes.FLYING_SPEED)) return "a zombie without luck got flying_speed";
                    return z.getAttributes().hasAttribute(Attributes.LUCK) ? "a zombie without luck or flying_speed reports luck" : null;
                });
            })
            .check("visual_only_creates_nothing", srv -> {
                LivingEntity z = createZombie(srv, "");
                return withExtraMapping(createMapping("onlyVisualChange"), () -> {
                    String r = near("attack_damage (onlyVisualChange keeps its own 5)", z.getAttributeValue(Attributes.ATTACK_DAMAGE), 5);
                    if (r != null) return r;
                    z.getAttribute(Attributes.ATTACK_DAMAGE);
                    return z.getAttributes().hasAttribute(Attributes.FLYING_SPEED) ? "onlyVisualChange created flying_speed" : null;
                });
            })
            .check("no_mapping_drops_saved_target", srv -> {
                // without the mapping a saved flying_speed record is dropped as vanilla does
                LivingEntity z = createZombie(srv, "," + TestCompat.attributesNbt(FLYING_SPEED, 26));
                return z.getAttributes().hasAttribute(Attributes.FLYING_SPEED) ? "a zombie loaded flying_speed with no mapping to create it" : null;
            })
            .run(srv -> Probe.cmd(srv, "kill @e[tag=" + ZOMBIE_C + "]"));
    }

    /** attack_damage -> flying_speed in this mode: equivalence 0.5, subtract 10, conversionEquivalence 0 (= 0.5). */
    static AttributeMappingEntry createMapping(String mode) {
        String source = TestCompat.id(TestCompat.attr(Attributes.ATTACK_DAMAGE));
        return new CompiledMapping(List.of(source), List.of(FLYING_SPEED), List.of(), 0.5, 0.0, mode, 10.0, "DEFAULT").toEntry();
    }

    /**
     * A fresh create_target zombie (extra SNBT after its tags). Its attack_damage base is set to 5 only when the
     * scene's mapping is not published yet, so the base is the zombie's own, not written through a mapping.
     */
    static LivingEntity createZombie(MinecraftServer srv, String extraNbt) {
        Probe.cmd(srv, "kill @e[tag=" + ZOMBIE_C + "]",
            "summon minecraft:zombie 6 -60 4 {NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"" + ZOMBIE_C + "\"]" + extraNbt + "}");
        LivingEntity z = Probe.living(srv, ZOMBIE_C);
        if (!createMappingPublished()) z.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(5);
        return z;
    }

    /** Whether the scene's attack_damage mapping is published right now. */
    static boolean createMappingPublished() {
        AttributeUnifier u = Attributifaction.getAttributeUnifier();
        return u != null && u.shouldUnify(TestCompat.id(TestCompat.attr(Attributes.ATTACK_DAMAGE)));
    }

    /** Creates the target in this mode and checks the source still reads 5 and the target got this base. */
    static String createdTarget(MinecraftServer srv, String mode, double targetBase) {
        LivingEntity z = createZombie(srv, "");
        if (z.getAttributes().hasAttribute(Attributes.FLYING_SPEED)) return "the zombie has flying_speed; the scene needs a target it lacks";
        return withExtraMapping(createMapping(mode), () -> {
            if (!createMappingPublished()) return "the " + mode + " mapping attack_damage -> flying_speed was not published";
            String r = near(mode + ": attack_damage value when flying_speed is created", z.getAttributeValue(Attributes.ATTACK_DAMAGE), 5);
            if (r != null) return r;
            if (!z.getAttributes().hasAttribute(Attributes.FLYING_SPEED)) return mode + ": no flying_speed after reading attack_damage";
            r = near(mode + ": attack_damage value after the creation", z.getAttributeValue(Attributes.ATTACK_DAMAGE), 5);
            if (r != null) return r;
            r = near(mode + ": attack_damage base after the creation", z.getAttributeBaseValue(Attributes.ATTACK_DAMAGE), 5);
            return r != null ? r : near(mode + ": created flying_speed base", z.getAttributeBaseValue(Attributes.FLYING_SPEED), targetBase);
        });
    }

    /** The default base of flying_speed, the base a fullReplacement mapping creates it with. */
    static double flyingSpeedDefault() {
        //? if >=1.20.5 {
        return Attributes.FLYING_SPEED.value().getDefaultValue();
        //?} else {
        /*return Attributes.FLYING_SPEED.getDefaultValue();
        *///?}
    }

    /** A new attribute map of this entity's type, as a freshly loaded entity has before its saved attributes are read. */
    @SuppressWarnings("unchecked")
    static net.minecraft.world.entity.ai.attributes.AttributeMap freshMap(LivingEntity like) {
        return new net.minecraft.world.entity.ai.attributes.AttributeMap(net.minecraft.world.entity.ai.attributes.DefaultAttributes.getSupplier(
            (net.minecraft.world.entity.EntityType<? extends LivingEntity>) like.getType()));
    }

    /** The map's saved attributes, as an entity save writes them. */
    static Object saveMap(net.minecraft.world.entity.ai.attributes.AttributeMap map) {
        //? if >=1.21.6 {
        /*return map.pack();
        *///?} else {
        return map.save();
        //?}
    }

    /** Loads attributes saved by {@link #saveMap}, as an entity load reads them. */
    @SuppressWarnings("unchecked")
    static void loadMap(net.minecraft.world.entity.ai.attributes.AttributeMap map, Object saved) {
        //? if >=1.21.6 {
        /*map.apply((List<net.minecraft.world.entity.ai.attributes.AttributeInstance.Packed>) saved);
        *///?} else {
        map.load((net.minecraft.nbt.ListTag) saved);
        //?}
    }

    /** Adds +2 through getAttribute(source): the created target gets +4 ({@code targetValue}), the source reads {@code sourceValue}. */
    static String createdTargetModifier(MinecraftServer srv, String mode, double targetValue, double sourceValue) {
        LivingEntity z = createZombie(srv, "");
        return withExtraMapping(createMapping(mode), () -> {
            z.getAttribute(Attributes.ATTACK_DAMAGE).addTransientModifier(TestCompat.modifier("ct_mod", 2, false));
            if (!z.getAttributes().hasAttribute(Attributes.FLYING_SPEED)) return mode + ": no flying_speed after getAttribute(attack_damage)";
            String r = near(mode + ": flying_speed after +2 attack_damage (base + 2 / 0.5)", z.getAttributeValue(Attributes.FLYING_SPEED), targetValue);
            return r != null ? r : near(mode + ": attack_damage after the modifier", z.getAttributeValue(Attributes.ATTACK_DAMAGE), sourceValue);
        });
    }

    /**
     * Publishes the loaded mappings plus {@code extra} (last, so it wins over a datapack mapping of the same source),
     * runs {@code body} and publishes the original config again, even when {@code body} throws. Everything runs on the
     * server thread within one step, so no tick or /reload sees the extra mapping.
     */
    static String withExtraMapping(AttributeMappingEntry extra, java.util.function.Supplier<String> body) {
        AttributificationConfig original = Attributifaction.getConfig();
        if (original == null) return "no Attributification config published";
        Attributifaction.init(new AttributificationConfig() {
            @Override
            public LogLevel getPlatformLogLevel() {
                return original.getPlatformLogLevel();
            }

            @Override
            public LogLevel getLogLevel() {
                return original.getLogLevel();
            }

            @Override
            public List<AttributeMappingEntry> getMappings() {
                List<AttributeMappingEntry> all = new ArrayList<>(original.getMappings());
                all.add(extra);
                return all;
            }
        });
        try {
            return body.get();
        } finally {
            Attributifaction.init(original);
        }
    }

    /**
     * Issue #2: an item bonus of a fullReplacement source goes to the target. Test datapack: armor -> max_health,
     * fullReplacement, equivalence and conversionEquivalence left at their defaults (1.0 and 0 = use equivalence).
     * A diamond chestplate gives armor +8 (toughness +2) in every version 1.20.1 - 26.x; a player's armor base is 0
     * and max_health base 20. So armor stays at 0 and max_health reads 20 + 8 / 1 = 28, with its base still 20.
     */
    static void fullReplacementItem(Script<MinecraftServer> s) {
        if (s.scene("full_replacement_item")) {
            s.run(srv -> SelfTest.player(srv).setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE)))
                .waitTicks(10)
                .check("item_source_frozen", srv ->
                    near("player armor with a diamond chestplate (fullReplacement: its base 0)", SelfTest.player(srv).getAttributeValue(Attributes.ARMOR), 0))
                .check("item_bonus_to_target", srv ->
                    near("player max_health with a diamond chestplate (20 + armor 8 / 1)", SelfTest.player(srv).getAttributeValue(Attributes.MAX_HEALTH), 28))
                .check("target_base_untouched", srv ->
                    near("player max_health base with a diamond chestplate", SelfTest.player(srv).getAttributeBaseValue(Attributes.MAX_HEALTH), 20));
        }
    }

    // ---------------------------------------------------------------- helpers
    static LivingEntity zombie(MinecraftServer srv) {
        return Probe.living(srv, ZOMBIE);
    }

    static LivingEntity regression(MinecraftServer srv) {
        return Probe.living(srv, ZOMBIE_R);
    }

    /** A fresh regression zombie: follow_range base 30 (attack_knockback reads 10), armor_toughness base 7. */
    static Script<MinecraftServer> fresh(Script<MinecraftServer> s) {
        return s.run(srv -> {
            Probe.cmd(srv, "kill @e[tag=" + ZOMBIE_R + "]",
                "summon minecraft:zombie 2 -60 4 {NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"" + ZOMBIE_R + "\"]}");
            LivingEntity z = regression(srv);
            z.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(30);
            z.getAttribute(Attributes.ARMOR_TOUGHNESS).setBaseValue(7);
        });
    }

    /** null while the regression zombie's target bases are the ones {@link #fresh} set. */
    static String targetBase(MinecraftServer srv, String when) {
        LivingEntity z = regression(srv);
        String r = near("follow_range base " + when, z.getAttributeBaseValue(Attributes.FOLLOW_RANGE), 30);
        return r != null ? r : near("armor_toughness base " + when, z.getAttributeBaseValue(Attributes.ARMOR_TOUGHNESS), 7);
    }

    /** A bidirectional mapping with equivalence 2 (not a pure alias, so chains are not flattened into it). */
    static CompiledMapping scaled(String source, String... targets) {
        return new CompiledMapping(List.of(source), List.of(targets), List.of(), 2.0, 0.0, "bidirectional", 0.0, "DEFAULT");
    }

    static <T> List<List<T>> permutations(List<T> items) {
        List<List<T>> out = new ArrayList<>();
        if (items.size() <= 1) {
            out.add(new ArrayList<>(items));
            return out;
        }
        for (int i = 0; i < items.size(); i++) {
            List<T> rest = new ArrayList<>(items);
            T head = rest.remove(i);
            for (List<T> tail : permutations(rest)) {
                tail.add(0, head);
                out.add(tail);
            }
        }
        return out;
    }

    static String near(String what, double actual, double expected) {
        return Probe.near(what, actual, expected, 1e-6);
    }

    static String sameName(String source, String target, String sourceKey, String targetKey) {
        return sourceKey.equals(targetKey) ? null : source + " is named " + sourceKey + ", expected the " + target + " name " + targetKey;
    }
}
