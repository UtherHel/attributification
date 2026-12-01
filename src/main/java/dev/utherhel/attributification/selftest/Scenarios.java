package dev.utherhel.attributification.selftest;

import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.AttributeUnifier;
import dev.utherhel.attributification.attribute.CompiledMapping;
import dev.utherhel.attributification.attribute.MappingCompiler;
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
                z.getAttribute(Attributes.ARMOR).removeModifier(TestCompat.modifier("fr_direct", 8, false));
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
