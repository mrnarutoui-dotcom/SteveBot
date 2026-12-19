package dev.stevebot;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.MemoryNPCDataStore;
import net.citizensnpcs.api.npc.NPCRegistry;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

public final class SteveBotPlugin extends JavaPlugin implements Listener, TabExecutor {
    public enum Pvp { OFF, RETALIATE, AGGRESSIVE }

    NPCRegistry reg;
    final Map<String, Bot> bots = new LinkedHashMap<>();
    Pvp pvp = Pvp.RETALIATE;

    @Override public void onEnable() {
        if (getServer().getPluginManager().getPlugin("Citizens") == null) {
            getLogger().severe("Citizens is required!");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        saveDefaultConfig();
        reg = CitizensAPI.createAnonymousNPCRegistry(new MemoryNPCDataStore());
        loadPvp();
        getServer().getPluginManager().registerEvents(this, this);
        getCommand("bot").setExecutor(this);
        getCommand("bot").setTabCompleter(this);
        getServer().getScheduler().runTaskTimer(this, () -> { for (Bot b : new ArrayList<>(bots.values())) b.tick(); }, 20, 2);
        getServer().getScheduler().runTaskLater(this, () -> {
            for (String n : getConfig().getStringList("auto-spawn")) spawn(n, spawnLoc());
        }, 60);
    }

    @Override public void onDisable() {
        for (Bot b : bots.values()) b.shutdown();
        bots.clear();
        if (reg != null) reg.deregisterAll();
    }

    void loadPvp() {
        try { pvp = Pvp.valueOf(getConfig().getString("pvp.mode", "retaliate").toUpperCase(Locale.ROOT)); } catch (Exception ignored) { pvp = Pvp.RETALIATE; }
    }

    Location spawnLoc() {
        World w = Bukkit.getWorlds().get(0);
        Location l = w.getSpawnLocation();
        l.setY(w.getHighestBlockYAt(l) + 1);
        return l;
    }

    Bot spawn(String name, Location l) {
        if (bots.containsKey(name.toLowerCase(Locale.ROOT))) return null;
        Bot b = new Bot(this, name, reg, l);
        bots.put(name.toLowerCase(Locale.ROOT), b);
        return b;
    }

    Bot byEntity(Entity e) {
        for (Bot b : bots.values()) if (b.isEntity(e)) return b;
        return null;
    }

    Bot find(String n) {
        if (n != null) { Bot b = bots.get(n.toLowerCase(Locale.ROOT)); if (b != null) return b; }
        return bots.values().stream().findFirst().orElse(null);
    }

    // ---------- events ----------
    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Bot b = byEntity(e.getEntity());
        if (b != null) b.onHit(e);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        Bot b = byEntity(e.getEntity());
        if (b != null) { e.getDrops().clear(); e.setDroppedExp(0); b.onDeath(); }
    }

    @EventHandler
    public void onChat(AsyncChatEvent e) {
        Player from = e.getPlayer();
        String msg = PlainTextComponentSerializer.plainText().serialize(e.message());
        getServer().getScheduler().runTask(this, () -> Talk.onChat(this, from, msg));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Bot b = find(null);
        if (b != null) getServer().getScheduler().runTaskLater(this, () -> Talk.say(b, "greet"), 60);
    }

    // ---------- commands ----------
    static final List<String> GOALS = List.of("wood", "stone", "coal", "iron", "flint", "house", "diamond", "obsidian", "portal", "nether", "netherite", "idle");

    @Override public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        if (!s.hasPermission("stevebot.admin")) { s.sendMessage("No permission."); return true; }
        if (a.length == 0) { s.sendMessage("/bot <spawn|remove|list|tp|goal|follow|stay|come|say|pvp|inv|target|reload>"); return true; }
        String sub = a[0].toLowerCase(Locale.ROOT);
        Player pl = s instanceof Player p ? p : null;
        switch (sub) {
            case "spawn" -> {
                String n = a.length > 1 ? a[1] : getConfig().getString("bot-name", "Steve");
                Location at = pl != null ? pl.getLocation() : spawnLoc();
                Bot b = spawn(n, at);
                s.sendMessage(b == null ? "Bot already exists." : "Spawned " + n);
            }
            case "remove" -> {
                if (a.length > 1 && a[1].equalsIgnoreCase("all")) { for (Bot b : bots.values()) b.shutdown(); bots.clear(); s.sendMessage("Removed all."); }
                else { Bot b = find(a.length > 1 ? a[1] : null); if (b == null) s.sendMessage("No bot."); else { b.shutdown(); bots.remove(b.name.toLowerCase(Locale.ROOT)); s.sendMessage("Removed " + b.name); } }
            }
            case "list" -> { for (Bot b : bots.values()) s.sendMessage(b.name + " : " + b.status() + (b.dead ? " (dead)" : "")); if (bots.isEmpty()) s.sendMessage("No bots."); }
            case "tp" -> { Bot b = find(a.length > 1 ? a[1] : null); if (b != null && pl != null && b.npc.isSpawned()) { b.cancelActionPublic(); b.npc.teleport(pl.getLocation(), org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN); } }
            case "goal" -> {
                if (a.length < 2) { s.sendMessage("goals: " + GOALS); return true; }
                int idx = GOALS.indexOf(a[1].toLowerCase(Locale.ROOT));
                Bot b = find(a.length > 2 ? a[2] : null);
                if (idx < 0 || b == null) { s.sendMessage("goals: " + GOALS); return true; }
                b.setStage(idx); s.sendMessage(b.name + " -> " + a[1]);
            }
            case "follow" -> { Bot b = find(a.length > 1 ? a[1] : null); if (b != null && pl != null) b.comeTo(pl, true); }
            case "come" -> { Bot b = find(a.length > 1 ? a[1] : null); if (b != null && pl != null) b.comeTo(pl, false); }
            case "stay" -> { Bot b = find(a.length > 1 ? a[1] : null); if (b != null) { b.stay = true; b.follow = null; } }
            case "say" -> { Bot b = find(null); if (b != null && a.length > 1) b.say(String.join(" ", Arrays.copyOfRange(a, 1, a.length))); }
            case "pvp" -> {
                if (a.length < 2) { s.sendMessage("pvp = " + pvp); return true; }
                try { pvp = Pvp.valueOf(a[1].toUpperCase(Locale.ROOT)); s.sendMessage("pvp = " + pvp); } catch (Exception ex) { s.sendMessage("off | retaliate | aggressive"); }
            }
            case "inv" -> { Bot b = find(a.length > 1 ? a[1] : null); if (b != null) s.sendMessage(b.inv.m.toString()); }
            case "target" -> {
                Bot b = find(null); Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : null;
                if (b != null && t != null) { b.forced = t; s.sendMessage(b.name + " attacks " + t.getName()); }
            }
            case "reload" -> { reloadConfig(); loadPvp(); s.sendMessage("Reloaded."); }
            default -> s.sendMessage("Unknown subcommand.");
        }
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> r = new ArrayList<>();
        if (a.length == 1) r.addAll(List.of("spawn", "remove", "list", "tp", "goal", "follow", "stay", "come", "say", "pvp", "inv", "target", "reload"));
        else if (a.length == 2 && a[0].equalsIgnoreCase("goal")) r.addAll(GOALS);
        else if (a.length == 2 && a[0].equalsIgnoreCase("pvp")) r.addAll(List.of("off", "retaliate", "aggressive"));
        r.removeIf(x -> !x.startsWith(a[a.length - 1].toLowerCase(Locale.ROOT)));
        return r;
    }
}
