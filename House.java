package dev.stevebot;

import org.bukkit.Material;
import java.util.*;
import static org.bukkit.Material.*;

final class House {
    /** block = what is placed, item = what it costs (null = free), data = optional blockdata string */
    record P(int x, int y, int z, Material block, Material item, String data) {}

    static List<P> plan(int size) {
        int h = size / 2;
        List<P> l = new ArrayList<>();
        for (int x = -h; x <= h; x++) for (int z = -h; z <= h; z++) l.add(new P(x, 0, z, OAK_PLANKS, OAK_PLANKS, null));
        for (int y = 1; y <= 3; y++)
            for (int x = -h; x <= h; x++)
                for (int z = -h; z <= h; z++) {
                    boolean edge = Math.abs(x) == h || Math.abs(z) == h;
                    if (!edge) continue;
                    if (x == 0 && z == h && y <= 2) continue; // door
                    boolean corner = Math.abs(x) == h && Math.abs(z) == h;
                    Material m = corner ? OAK_LOG : COBBLESTONE;
                    l.add(new P(x, y, z, m, m, null));
                }
        l.add(new P(-1, 1, -h + 1, CRAFTING_TABLE, CRAFTING_TABLE, null));
        l.add(new P(0, 1, -h + 1, FURNACE, FURNACE, null));
        l.add(new P(1, 1, -h + 1, CHEST, CHEST, null));
        int k = h - 1;
        l.add(new P(k, 1, k, TORCH, TORCH, null));
        l.add(new P(-k, 1, k, TORCH, TORCH, null));
        l.add(new P(k, 1, -k, TORCH, TORCH, null));
        l.add(new P(-k, 1, -k, TORCH, TORCH, null));
        for (int x = -h; x <= h; x++) for (int z = -h; z <= h; z++) l.add(new P(x, 4, z, OAK_PLANKS, OAK_PLANKS, null));
        l.add(new P(0, 1, h, OAK_DOOR, OAK_DOOR, "minecraft:oak_door[facing=south,half=lower,hinge=left,open=false]"));
        l.add(new P(0, 2, h, OAK_DOOR, null, "minecraft:oak_door[facing=south,half=upper,hinge=left,open=false]"));
        return l;
    }
}
