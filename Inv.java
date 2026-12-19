package dev.stevebot;

import org.bukkit.Material;
import org.bukkit.Tag;
import java.util.*;
import static org.bukkit.Material.*;

/** Virtual inventory + mini crafting system. */
final class Inv {
    record Rec(Material out, int n, Map<Material, Integer> in) {}
    static final Map<Material, Rec> R = new EnumMap<>(Material.class);
    static final String[] TIERS = {"", "WOODEN", "STONE", "IRON", "DIAMOND"};

    static void rec(Material out, int n, Object... in) {
        Map<Material, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < in.length; i += 2) m.put((Material) in[i], (Integer) in[i + 1]);
        R.put(out, new Rec(out, n, m));
    }

    static {
        rec(OAK_PLANKS, 4, OAK_LOG, 1);
        rec(STICK, 4, OAK_PLANKS, 2);
        rec(CRAFTING_TABLE, 1, OAK_PLANKS, 4);
        rec(CHEST, 1, OAK_PLANKS, 8);
        rec(FURNACE, 1, COBBLESTONE, 8);
        rec(TORCH, 4, COAL, 1, STICK, 1);
        rec(BUCKET, 1, IRON_INGOT, 3);
        rec(SHIELD, 1, OAK_PLANKS, 6, IRON_INGOT, 1);
        rec(FLINT_AND_STEEL, 1, IRON_INGOT, 1, FLINT, 1);
        rec(GOLD_INGOT, 1, GOLD_NUGGET, 9);
        rec(NETHERITE_INGOT, 1, NETHERITE_SCRAP, 4, GOLD_INGOT, 4);
        rec(OAK_DOOR, 3, OAK_PLANKS, 6);
        Material[] mats = {null, OAK_PLANKS, COBBLESTONE, IRON_INGOT, DIAMOND};
        for (int i = 1; i <= 4; i++) {
            String t = TIERS[i];
            Material m = mats[i];
            rec(Material.valueOf(t + "_PICKAXE"), 1, m, 3, STICK, 2);
            rec(Material.valueOf(t + "_AXE"), 1, m, 3, STICK, 2);
            rec(Material.valueOf(t + "_SHOVEL"), 1, m, 1, STICK, 2);
            rec(Material.valueOf(t + "_SWORD"), 1, m, 2, STICK, 1);
        }
        for (String t : new String[]{"IRON", "DIAMOND"}) {
            Material m = t.equals("IRON") ? IRON_INGOT : DIAMOND;
            rec(Material.valueOf(t + "_HELMET"), 1, m, 5);
            rec(Material.valueOf(t + "_CHESTPLATE"), 1, m, 8);
            rec(Material.valueOf(t + "_LEGGINGS"), 1, m, 7);
            rec(Material.valueOf(t + "_BOOTS"), 1, m, 4);
        }
    }

    final Map<Material, Integer> m = new EnumMap<>(Material.class);

    static Material norm(Material x) {
        if (Tag.OVERWORLD_NATURAL_LOGS.isTagged(x)) return OAK_LOG;
        if (Tag.PLANKS.isTagged(x)) return OAK_PLANKS;
        if (x == COBBLED_DEEPSLATE) return COBBLESTONE;
        return x;
    }

    int count(Material x) { return m.getOrDefault(x, 0); }
    void add(Material x, int n) { if (n > 0 && !x.isAir()) m.merge(norm(x), n, Integer::sum); }

    boolean take(Material x, int n) {
        int c = count(x);
        if (c < n) return false;
        if (c == n) m.remove(x); else m.put(x, c - n);
        return true;
    }

    static int tier(Material x) {
        String n = x.name();
        if (n.startsWith("NETHERITE")) return 5;
        if (n.startsWith("DIAMOND")) return 4;
        if (n.startsWith("IRON")) return 3;
        if (n.startsWith("STONE")) return 2;
        if (n.startsWith("WOODEN")) return 1;
        return 0;
    }

    /** best item whose name ends with _SUFFIX (PICKAXE, SWORD, HELMET ...) */
    Material best(String suffix) {
        Material b = null; int bt = -1;
        for (Material k : m.keySet())
            if (k.name().endsWith("_" + suffix) && tier(k) > bt) { b = k; bt = tier(k); }
        return b;
    }

    /** ensure we own at least `want` of `out`, crafting intermediates recursively */
    boolean make(Material out, int want) {
        int guard = 0;
        while (count(out) < want && guard++ < 64) {
            Rec r = R.get(out);
            if (r == null) return false;
            for (int pass = 0; pass < 6; pass++) {
                boolean ok = true;
                for (Map.Entry<Material, Integer> e : r.in().entrySet())
                    if (count(e.getKey()) < e.getValue()) { ok = false; if (!make(e.getKey(), e.getValue())) return false; }
                if (ok) break;
            }
            for (Map.Entry<Material, Integer> e : r.in().entrySet()) if (!take(e.getKey(), e.getValue())) return false;
            add(out, r.n());
        }
        return count(out) >= want;
    }
}
