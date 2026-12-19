package dev.stevebot;

import net.citizensnpcs.api.ai.Navigator;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import net.citizensnpcs.trait.SkinTrait;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Orientable;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

import static org.bukkit.Material.*;

/** One AI player. Stages: 0 wood,1 stone,2 coal,3 iron,4 flint,5 house,6 diamond,7 obsidian,8 portal,9 enter nether,10 netherite,11 idle */
final class Bot {
    static final int SURF = Integer.MIN_VALUE;
    static final Set<Material> LOGS = Tag.OVERWORLD_NATURAL_LOGS.getValues();
    static final Set<Material> S_STONE = EnumSet.of(STONE, DEEPSLATE), S_COAL = EnumSet.of(COAL_ORE, DEEPSLATE_COAL_ORE),
            S_IRON = EnumSet.of(IRON_ORE, DEEPSLATE_IRON_ORE), S_DIA = EnumSet.of(DIAMOND_ORE, DEEPSLATE_DIAMOND_ORE),
            S_GRAVEL = EnumSet.of(GRAVEL), S_OBS = EnumSet.of(OBSIDIAN), S_DEBRIS = EnumSet.of(ANCIENT_DEBRIS),
            S_GOLD = EnumSet.of(NETHER_GOLD_ORE);
    static final BlockFace[] FACES = {BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
    static final LinkedHashMap<Material, Double> FOOD = new LinkedHashMap<>();
    static final Map<Material, Material> RAW = new LinkedHashMap<>();
    static final String[] UP = {"SWORD", "CHESTPLATE", "PICKAXE", "LEGGINGS", "HELMET", "BOOTS"};
    static final String[] ST_FA = {"دارم چوب جمع میکنم", "دارم سنگ میکنم", "دنبال زغالم", "دنبال آهنم", "دنبال فلینتم", "دارم خونه میسازم",
            "دنبال الماسم", "دنبال آبسیدینم", "دارم پورتال میسازم", "دارم میرم ندر", "تو ندر دنبال نداریتم", "بیکارم و ول میگردم"};
    static final String[] ST_EN = {"collecting wood", "mining stone", "looking for coal", "looking for iron", "looking for flint", "building a house",
            "looking for diamonds", "getting obsidian", "building a portal", "heading to the nether", "hunting netherite", "idling"};

    static {
        FOOD.put(GOLDEN_APPLE, 6.0); FOOD.put(COOKED_BEEF, 5.0); FOOD.put(COOKED_PORKCHOP, 5.0); FOOD.put(COOKED_MUTTON, 4.5);
        FOOD.put(COOKED_CHICKEN, 3.5); FOOD.put(BREAD, 3.0); FOOD.put(APPLE, 1.5); FOOD.put(BEEF, 1.5); FOOD.put(PORKCHOP, 1.5);
        FOOD.put(MUTTON, 1.2); FOOD.put(CHICKEN, 1.0);
        RAW.put(BEEF, COOKED_BEEF); RAW.put(PORKCHOP, COOKED_PORKCHOP); RAW.put(MUTTON, COOKED_MUTTON); RAW.put(CHICKEN, COOKED_CHICKEN);
    }

    record Job(Material in, Material out, int n, long end, Block spot) {}

    final SteveBotPlugin pl; final String name; final NPC npc; final Inv inv = new Inv(); final Random rnd = new Random();
    long t; int stage; boolean fa = true;
    boolean dead; long respawnAt, recoverUntil; Location last, deathLoc, home, lastGo; double lastHp = 20;
    // action
    Block goalB, cur, apprFor; Set<Material> goalSet; double prog; final ArrayDeque<Block> q = new ArrayDeque<>();
    Location mv, appr, lastP, wander; int mvT, stuckN, hx = 1, hz = 0, digSteps; boolean dig; long scanT, wanderT;
    // combat
    LivingEntity forced; Entity lastAtt; long lastHitT, lastAtk, lastShot, strafeT, eatUntil, wtapUntil, huntCd; int strafe = 1; boolean fighting;
    // misc
    Player follow; long followUntil; boolean stay, equipDirty = true; final Map<Material, Integer> uses = new EnumMap<>(Material.class);
    long nextChat, stageT, enterT, lootT, lastReplyT; final Set<UUID> ignore = new HashSet<>();
    Set<Long> tickets = new HashSet<>(); World ticketW;
    Job smelt;
    List<House.P> plan; int planI; Location hc; boolean houseBuilt;
    boolean portalBuilt; Location portalLoc, netherPortal, pO; int pStep, nCrafted;

    Bot(SteveBotPlugin pl, String name, NPCRegistry reg, Location l) {
        this.pl = pl; this.name = name;
        npc = reg.createNPC(EntityType.PLAYER, name);
        npc.setProtected(false);
        String skin = pl.getConfig().getString("skin", "");
        npc.getOrAddTrait(SkinTrait.class).setSkinName(skin == null || skin.isEmpty() ? name : skin);
        npc.data().setPersistent("removefromtablist", false);
        npc.getNavigator().getDefaultParameters().range(120f).speedModifier(1.15f).distanceMargin(1.0);
        npc.spawn(l);
        last = l.clone();
        nextChat = 20 * 60;
        fa = !"en".equalsIgnoreCase(pl.getConfig().getString("talk.language", "fa"));
    }

    // ---------- basics ----------
    Player P() { return npc.isSpawned() && npc.getEntity() instanceof Player p ? p : null; }
    Navigator nav() { return npc.getNavigator(); }
    void say(String s) { Bukkit.broadcast(Component.text("<" + name + "> " + s)); }
    String status() { return (fa ? "الان " : "Right now I'm ") + (fa ? ST_FA : ST_EN)[Math.min(stage, 11)] + "."; }
    boolean isEntity(Entity e) { return e != null && npc.isSpawned() && npc.getEntity() != null && npc.getEntity().getUniqueId().equals(e.getUniqueId()); }

    void go(Location l) {
        if (l == null) return;
        if (lastGo != null && lastGo.getWorld() == l.getWorld() && lastGo.distanceSquared(l) < 0.5 && nav().isNavigating()) return;
        lastGo = l.clone();
        nav().setTarget(l);
    }
    void stopNav() { nav().cancelNavigation(); lastGo = null; }

    void comeTo(Player who, boolean forever) { stay = false; follow = who; followUntil = forever ? Long.MAX_VALUE : t + 600; cancelAction(); }
    void setStage(int s) { stage = s; stageT = t; stay = false; follow = null; cancelAction(); }

    void shutdown() { clearTickets(); if (npc.isSpawned()) npc.despawn(); npc.destroy(); }

    // ---------- main tick (every 2 ticks) ----------
    void tick() {
        t += 2;
        if (dead) { if (t >= respawnAt) { if (npc.isSpawned()) npc.despawn(); respawn(); } return; }
        if (!npc.isSpawned()) {
            if (t - lastHitT < 100) onDeath();
            else if (t % 100 == 0 && last != null) npc.spawn(last);
            return;
        }
        Player p = P();
        if (p == null || p.isDead()) return;
        last = p.getLocation(); lastHp = p.getHealth();
        if (t % 20 == 0) tickets(p);
        pickup(p); regen(p);
        if (equipDirty) equip(p);
        if (t < eatUntil) return;
        LivingEntity th = threat(p);
        if (th != null) { fight(p, th); return; }
        if (fighting) { fighting = false; stopNav(); p.setSprinting(false); }
        if (tryEat(p, false)) return;
        talkIdle(p);
        work(p);
    }

    void tickets(Player p) {
        World w = p.getWorld();
        if (ticketW != null && ticketW != w) clearTickets();
        int cx = p.getLocation().getBlockX() >> 4, cz = p.getLocation().getBlockZ() >> 4;
        Set<Long> nw = new HashSet<>();
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) nw.add(((long) (cx + dx) << 32) | ((cz + dz) & 0xffffffffL));
        for (long k : nw) if (!tickets.contains(k)) w.addPluginChunkTicket((int) (k >> 32), (int) k, pl);
        for (long k : tickets) if (!nw.contains(k)) w.removePluginChunkTicket((int) (k >> 32), (int) k, pl);
        tickets = nw; ticketW = w;
    }
    void clearTickets() {
        if (ticketW != null) for (long k : tickets) ticketW.removePluginChunkTicket((int) (k >> 32), (int) k, pl);
        tickets = new HashSet<>(); ticketW = null;
    }

    void pickup(Player p) {
        for (Entity e : p.getNearbyEntities(1.6, 1.2, 1.6))
            if (e instanceof Item it && it.getPickupDelay() <= 0 && it.isValid()) {
                ItemStack s = it.getItemStack();
                inv.add(s.getType(), s.getAmount()); it.remove(); equipDirty = true;
                p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.3f, 1f);
            }
    }

    void regen(Player p) { if (t - lastHitT > 100 && t % 40 == 0 && p.getHealth() < 20) p.setHealth(Math.min(20, p.getHealth() + 1)); }

    void equip(Player p) {
        equipDirty = false;
        Material h = inv.best("HELMET"), c = inv.best("CHESTPLATE"), l = inv.best("LEGGINGS"), b = inv.best("BOOTS");
        p.getInventory().setHelmet(h == null ? null : new ItemStack(h));
        p.getInventory().setChestplate(c == null ? null : new ItemStack(c));
        p.getInventory().setLeggings(l == null ? null : new ItemStack(l));
        p.getInventory().setBoots(b == null ? null : new ItemStack(b));
        p.getInventory().setItemInOffHand(inv.count(SHIELD) > 0 ? new ItemStack(SHIELD) : null);
    }

    void hold(Player p, Material m) {
        ItemStack c = p.getInventory().getItemInMainHand();
        if (m == null) { if (!c.getType().isAir()) p.getInventory().setItemInMainHand(null); }
        else if (c.getType() != m) p.getInventory().setItemInMainHand(new ItemStack(m));
    }

    void use(Material m) {
        int max = switch (Inv.tier(m)) { case 1 -> 59; case 2 -> 131; case 3 -> 250; case 4 -> 1561; case 5 -> 2031; default -> 100000; };
        int u = uses.merge(m, 1, Integer::sum);
        if (u >= max) {
            uses.remove(m); inv.take(m, 1); equipDirty = true;
            Player p = P(); if (p != null) p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, 1f, 1f);
        }
    }

    int foodCount() { int n = 0; for (Material m : FOOD.keySet()) n += inv.count(m); return n; }

    boolean tryEat(Player p, boolean urgent) {
        if (t < eatUntil) return false;
        double hp = p.getHealth();
        if (!urgent && hp > 13) return false;
        for (Map.Entry<Material, Double> e : FOOD.entrySet()) {
            Material m = e.getKey();
            if (m == GOLDEN_APPLE && !urgent) continue;
            if (inv.count(m) <= 0) continue;
            inv.take(m, 1); eatUntil = t + 32;
            p.setHealth(Math.min(20, hp + e.getValue()));
            if (m == GOLDEN_APPLE) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 2400, 0));
                p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 100, 1));
            }
            p.getWorld().playSound(p.getLocation(), Sound.ENTITY_GENERIC_EAT, 1f, 1f);
            hold(p, m); stopNav();
            return true;
        }
        return false;
    }

    void talkIdle(Player p) {
        if (!pl.getConfig().getBoolean("talk.enabled", true) || t < nextChat) return;
        int mn = pl.getConfig().getInt("talk.idle-min-seconds", 150), mx = pl.getConfig().getInt("talk.idle-max-seconds", 420);
        nextChat = t + 20L * (mn + rnd.nextInt(Math.max(1, mx - mn)));
        for (Player o : Bukkit.getOnlinePlayers())
            if (o.getWorld() == p.getWorld() && o.getLocation().distanceSquared(p.getLocation()) < 3600) { Talk.say(this, "jokes"); return; }
    }

    // ---------- death / respawn ----------
    void onDeath() {
        if (dead) return;
        dead = true;
        if (last != null) {
            deathLoc = last.clone();
            for (Map.Entry<Material, Integer> e : inv.m.entrySet()) {
                int n = e.getValue();
                while (n > 0) { int c = Math.min(n, 64); last.getWorld().dropItemNaturally(last, new ItemStack(e.getKey(), c)); n -= c; }
            }
        }
        inv.m.clear(); uses.clear(); cancelAction(); smelt = null; forced = null; lastAtt = null; equipDirty = true;
        respawnAt = t + 20L * pl.getConfig().getInt("respawn-delay-seconds", 4);
        if (pl.getConfig().getBoolean("recover-items", true)) recoverUntil = respawnAt + 20 * 120;
        Talk.say(this, "deaths");
    }

    void respawn() {
        Location l = home != null ? home.clone() : pl.spawnLoc();
        if (npc.spawn(l)) {
            dead = false; last = l; equipDirty = true; lastHitT = -1000;
            Player p = P(); if (p != null) p.setHealth(20);
            Talk.say(this, "respawn");
        } else respawnAt = t + 40;
    }

    void onHit(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        if (d instanceof Projectile pr && pr.getShooter() instanceof Entity s) d = s;
        Player p = P();
        if (p == null || d.getUniqueId().equals(p.getUniqueId())) return;
        lastAtt = d; lastHitT = t;
        if (inv.count(SHIELD) > 0 && rnd.nextDouble() < pl.getConfig().getDouble("pvp.shield-block-chance", 0.5)) {
            Vector to = d.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
            Vector face = p.getLocation().getDirection().setY(0);
            if (to.lengthSquared() > 0 && face.lengthSquared() > 0 && face.normalize().dot(to.normalize()) > 0.3) {
                e.setCancelled(true);
                p.getWorld().playSound(p.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1f, 1f);
            }
        }
    }

    // ---------- combat ----------
    boolean pvpOk(Player q) {
        GameMode g = q.getGameMode();
        if (g != GameMode.SURVIVAL && g != GameMode.ADVENTURE) return false;
        if (q.isDead() || q.hasPermission("stevebot.exempt")) return false;
        return !pl.getConfig().getStringList("pvp.exempt-players").contains(q.getName());
    }

    LivingEntity threat(Player p) {
        if (forced != null && forced.isValid() && !forced.isDead() && forced.getWorld() == p.getWorld()) return forced;
        forced = null;
        SteveBotPlugin.Pvp mode = pl.pvp;
        if (lastAtt instanceof LivingEntity le && le.isValid() && !le.isDead() && t - lastHitT < 300 && le.getWorld() == p.getWorld()) {
            if (!(le instanceof Player lp) || (mode != SteveBotPlugin.Pvp.OFF && pvpOk(lp))) return le;
        }
        Location me = p.getLocation(); LivingEntity best = null; double bd = Double.MAX_VALUE;
        double range = pl.getConfig().getDouble("pvp.aggro-range", 20);
        boolean hungry = t >= huntCd && foodCount() == 0 && p.getHealth() < 16;
        for (Entity e : p.getNearbyEntities(Math.max(14, range), 10, Math.max(14, range))) {
            if (!(e instanceof LivingEntity le) || le.isDead() || pl.byEntity(e) != null) continue;
            boolean ok = false; double lim = 14;
            if (e instanceof Enemy && !(e instanceof Enderman) && !(e instanceof Warden) && !(e instanceof PiglinAbstract))
                ok = !(e instanceof PigZombie pz) || pz.isAngry();
            else if (e instanceof Player q && mode == SteveBotPlugin.Pvp.AGGRESSIVE && pvpOk(q)) { ok = true; lim = range; }
            else if (hungry && (e instanceof Cow || e instanceof Pig || e instanceof Sheep || e instanceof Chicken)) { ok = true; lim = 16; }
            if (!ok) continue;
            double d = e.getLocation().distanceSquared(me);
            if (d <= lim * lim && d < bd) { bd = d; best = le; }
        }
        return best;
    }

    double weaponDmg(Material w) {
        if (w == null) return 1;
        int ti = Inv.tier(w);
        return w.name().endsWith("_SWORD") ? 3 + ti : 7 + (ti >= 2 ? 2 : 0);
    }

    void flee(Player p, Location from) {
        Vector v = p.getLocation().toVector().subtract(from.toVector()).setY(0);
        if (v.lengthSquared() < 0.01) v = new Vector(1, 0, 0);
        v.normalize().multiply(16);
        p.setSprinting(true);
        go(p.getLocation().add(v));
    }

    void fight(Player p, LivingEntity tg) {
        fighting = true; cancelAction();
        Location me = p.getLocation(), tl = tg.getLocation();
        double d = me.distance(tl), hp = p.getHealth();
        if (hp <= 8 && tryEat(p, true)) return;
        if (hp <= 5 && inv.count(GOLDEN_APPLE) == 0) { flee(p, tl); return; }
        npc.faceLocation(tg.getEyeLocation());
        Material w = inv.best("SWORD");
        if (w == null) w = inv.best("AXE");
        hold(p, w);
        boolean bow = inv.count(BOW) > 0 && inv.count(ARROW) > 0 && d > 7 && d < 28 && p.hasLineOfSight(tg);
        if (bow) {
            hold(p, BOW); stopNav();
            if (t - lastShot >= 30) {
                lastShot = t; inv.take(ARROW, 1);
                Vector dir = tg.getEyeLocation().toVector().subtract(p.getEyeLocation().toVector());
                double dist = dir.length(); dir.normalize(); dir.setY(dir.getY() + Math.min(0.35, dist * 0.012));
                p.launchProjectile(Arrow.class, dir.multiply(2.9));
                p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ARROW_SHOOT, 1f, 1f);
            }
            return;
        }
        if (tg instanceof Creeper && d < 3.2 && t % 40 < 14) { flee(p, tl); return; }
        if (d > 3.1) {
            p.setSprinting(true);
            if (t >= wtapUntil && (t % 6 == 0 || !nav().isNavigating())) go(tl);
        } else {
            if (t - strafeT > 26) { strafe = -strafe; strafeT = t; }
            if (t % 8 == 0) {
                Vector v = me.toVector().subtract(tl.toVector()).setY(0);
                if (v.lengthSquared() > 0.01) { v.normalize().multiply(2.5).rotateAroundY(Math.toRadians(28 * strafe)); go(tl.clone().add(v)); }
            }
            attack(p, tg, w, d);
        }
    }

    void attack(Player p, LivingEntity tg, Material w, double d) {
        long cd = w != null && w.name().endsWith("_AXE") ? 20 : 12;
        if (t - lastAtk < cd || d > 3.3) return;
        lastAtk = t; wtapUntil = t + 4; p.setSprinting(false);
        p.swingMainHand();
        double dmg = weaponDmg(w);
        if (rnd.nextDouble() < pl.getConfig().getDouble("pvp.crit-chance", 0.45)) {
            dmg *= 1.5;
            tg.getWorld().spawnParticle(Particle.CRIT, tg.getEyeLocation(), 12, .3, .3, .3, .1);
            p.getWorld().playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 1f);
        } else p.getWorld().playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 1f, 1f);
        tg.damage(dmg, p);
        if (w != null) use(w);
        if (tg.isDead()) {
            forced = null; lastAtt = null; huntCd = t + 600;
            if (tg instanceof Player) Talk.say(this, "taunts");
        }
    }

    // ---------- work ----------
    void work(Player p) {
        if (smelt != null) { smeltStep(p); return; }
        if (stay) { stopNav(); return; }
        if (follow != null) {
            if (!follow.isOnline() || t > followUntil) follow = null;
            else {
                if (follow.getWorld() != p.getWorld() || p.getLocation().distance(follow.getLocation()) > 40) npc.teleport(follow.getLocation(), TeleportCause.PLUGIN);
                else if (p.getLocation().distance(follow.getLocation()) > 4) go(follow.getLocation());
                else { stopNav(); if (followUntil != Long.MAX_VALUE) follow = null; }
                return;
            }
        }
        if (recoverUntil > t && recover(p)) return;
        if (loot(p)) return;
        for (Map.Entry<Material, Material> e : RAW.entrySet())
            if (inv.count(e.getKey()) >= 2 && inv.count(FURNACE) > 0 && startSmelt(e.getKey(), e.getValue())) return;
        boolean ok = switch (stage) {
            case 0 -> sWood();
            case 1 -> sStone();
            case 2 -> sCoal();
            case 3 -> sIron();
            case 4 -> sFlint();
            case 5 -> sHouse(p);
            case 6 -> sDiamond();
            case 7 -> sObsidian();
            case 8 -> sPortal(p);
            case 9 -> sEnter(p);
            case 10 -> sNetherite(p);
            default -> { idle(p); yield false; }
        };
        if (ok) {
            stage++; stageT = t; cancelAction();
            if (rnd.nextInt(3) == 0) Talk.say(this, "progress");
        }
    }

    boolean recover(Player p) {
        if (deathLoc == null || deathLoc.getWorld() != p.getWorld()) { recoverUntil = 0; return false; }
        boolean any = false;
        for (Entity e : deathLoc.getWorld().getNearbyEntities(deathLoc, 8, 8, 8)) if (e instanceof Item) { any = true; break; }
        if (!any) { recoverUntil = 0; return false; }
        if (p.getLocation().distance(deathLoc) > 2.5) { go(deathLoc); return true; }
        return false;
    }

    boolean loot(Player p) {
        Item best = null; double bd = 36;
        for (Entity e : p.getNearbyEntities(6, 3, 6))
            if (e instanceof Item it && !ignore.contains(it.getUniqueId()) && it.getPickupDelay() <= 40) {
                double d = e.getLocation().distanceSquared(p.getLocation());
                if (d < bd) { bd = d; best = it; }
            }
        if (best == null) { lootT = 0; return false; }
        if (lootT == 0) lootT = t;
        if (t - lootT > 160) { ignore.add(best.getUniqueId()); lootT = 0; return false; }
        go(best.getLocation());
        return true;
    }

    int surfY() { Location l = P().getLocation(); return l.getWorld().getHighestBlockYAt(l, HeightMap.MOTION_BLOCKING_NO_LEAVES); }
    int stoneY() { return Math.max(P().getWorld().getMinHeight() + 5, surfY() - 8); }
    int logEq() { return inv.count(OAK_LOG) + inv.count(OAK_PLANKS) / 4; }
    boolean wood(int n) { return gather(LOGS, this::logEq, n, SURF); }
    boolean isNether(Player p) { return p.getWorld().getEnvironment() == World.Environment.NETHER; }

    boolean pick(int tier) {
        Material b = inv.best("PICKAXE");
        if (b != null && Inv.tier(b) >= tier) return true;
        for (int tr = 4; tr >= tier; tr--)
            if (tr >= 1 && inv.make(Material.valueOf(Inv.TIERS[tr] + "_PICKAXE"), 1)) { equipDirty = true; return true; }
        Player p = P();
        if (p != null && isNether(p)) { stage = 11; return false; }
        int s = tier >= 4 ? 6 : tier == 3 ? 3 : tier == 2 ? 1 : 0;
        if (stage > s) setStage(s);
        return false;
    }

    // ---------- stages ----------
    boolean sWood() {
        if (!gather(LOGS, () -> inv.count(OAK_LOG), 16, SURF)) return false;
        inv.make(WOODEN_PICKAXE, 1); inv.make(WOODEN_AXE, 1); inv.make(WOODEN_SWORD, 1);
        equipDirty = true; return true;
    }

    boolean sStone() {
        if (!pick(1)) return false;
        if (!wood(6)) return false;
        if (!gather(S_STONE, () -> inv.count(COBBLESTONE), 40, stoneY())) return false;
        inv.make(STONE_PICKAXE, 1); inv.make(STONE_SWORD, 1); inv.make(STONE_AXE, 1); inv.make(FURNACE, 1);
        equipDirty = true; return true;
    }

    boolean sCoal() {
        if (!pick(1)) return false;
        return gather(S_COAL, () -> inv.count(COAL), 8, Math.max(P().getWorld().getMinHeight() + 5, 48));
    }

    boolean sIron() {
        if (!pick(2)) return false;
        if (!gather(S_IRON, () -> inv.count(RAW_IRON) + inv.count(IRON_INGOT), 34, 16)) return false;
        if (inv.count(RAW_IRON) > 0) { startSmelt(RAW_IRON, IRON_INGOT); return false; }
        if (!wood(12)) return false;
        inv.make(IRON_PICKAXE, 1); inv.make(IRON_SWORD, 1); inv.make(BUCKET, 1);
        inv.make(IRON_CHESTPLATE, 1); inv.make(IRON_LEGGINGS, 1); inv.make(IRON_HELMET, 1); inv.make(IRON_BOOTS, 1); inv.make(SHIELD, 1);
        equipDirty = true; return true;
    }

    boolean sFlint() {
        if (!pick(2)) return false;
        if (inv.count(FLINT_AND_STEEL) > 0) return true;
        if (inv.count(FLINT) == 0) {
            if (t - stageT > 20 * 240) return true; // give up
            gather(S_GRAVEL, () -> inv.count(FLINT), 1, 40);
            return false;
        }
        inv.make(FLINT_AND_STEEL, 1);
        return true;
    }

    boolean surface(Player p) {
        if (busyDig()) { actStep(p); return false; }
        if (p.getLocation().getBlockY() >= surfY() - 2) return true;
        tunnel(p, surfY());
        return false;
    }

    boolean sHouse(Player p) {
        if (houseBuilt || !pl.getConfig().getBoolean("house.auto-build", true)) return true;
        int size = Math.max(5, pl.getConfig().getInt("house.size", 7) | 1);
        if (plan == null) {
            List<House.P> pp = House.plan(size);
            Map<Material, Integer> need = new EnumMap<>(Material.class);
            for (House.P b : pp) if (b.item() != null) need.merge(b.item(), 1, Integer::sum);
            int planks = need.getOrDefault(OAK_PLANKS, 0) + 4 * need.getOrDefault(CRAFTING_TABLE, 0) + 8 * need.getOrDefault(CHEST, 0) + 8;
            int logs = need.getOrDefault(OAK_LOG, 0) + (int) Math.ceil(planks / 4.0 * 1.1) + 2;
            int cobble = need.getOrDefault(COBBLESTONE, 0) + 8 * need.getOrDefault(FURNACE, 0) + 6;
            if (!gather(LOGS, () -> inv.count(OAK_LOG), logs, SURF)) return false;
            if (!gather(S_STONE, () -> inv.count(COBBLESTONE), cobble, stoneY())) return false;
            if (!surface(p)) return false;
            World w = p.getWorld(); int bx = p.getLocation().getBlockX(), bz = p.getLocation().getBlockZ(), x = bx + 7, y = 0;
            for (int i = 0; i < 8; i++) {
                y = w.getHighestBlockYAt(x, bz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
                if (!w.getBlockAt(x, y, bz).isLiquid()) break;
                x += 5;
            }
            hc = new Location(w, x, y, bz);
            int h = size / 2;
            for (int dx = -h - 1; dx <= h + 1; dx++) for (int dz = -h - 1; dz <= h + 1; dz++) {
                for (int yy = y - 1; yy >= y - 6; yy--) {
                    Block b = w.getBlockAt(x + dx, yy, bz + dz);
                    if (b.getType().isSolid()) break;
                    b.setType(COBBLESTONE, false);
                }
                for (int yy = y; yy <= y + 7; yy++) w.getBlockAt(x + dx, yy, bz + dz).setType(AIR, false);
            }
            plan = pp; planI = 0;
            return false;
        }
        if (planI >= plan.size()) { home = hc.clone().add(.5, 1, .5); houseBuilt = true; plan = null; return true; }
        int h = size / 2;
        House.P b = plan.get(planI);
        Location stand = b.data() != null ? hc.clone().add(.5, 1, h + 2.5) : hc.clone().add(.5, 1, .5);
        if (p.getLocation().distanceSquared(stand) > 2.5) { go(stand); return false; }
        stopNav();
        if (t % 4 != 0) return false;
        planI++;
        Block bl = hc.getWorld().getBlockAt(hc.getBlockX() + b.x(), hc.getBlockY() + b.y(), hc.getBlockZ() + b.z());
        if (b.item() != null) { if (!inv.make(b.item(), 1)) return false; inv.take(b.item(), 1); }
        BlockData bd = b.data() != null ? Bukkit.createBlockData(b.data()) : b.block().createBlockData();
        npc.faceLocation(bl.getLocation().add(.5, .5, .5)); p.swingMainHand();
        bl.setBlockData(bd, false);
        bl.getWorld().playSound(bl.getLocation(), bd.getSoundGroup().getPlaceSound(), 1f, 1f);
        return false;
    }

    boolean sDiamond() {
        if (!pick(3)) return false;
        int target = pl.getConfig().getInt("diamond.target", 13);
        if (!gather(S_DIA, () -> inv.count(DIAMOND), target, P().getWorld().getMinHeight() + 6)) return false;
        inv.make(DIAMOND_PICKAXE, 1); inv.make(DIAMOND_SWORD, 1); inv.make(DIAMOND_CHESTPLATE, 1);
        equipDirty = true; return true;
    }

    boolean sObsidian() {
        if (portalBuilt || inv.count(OBSIDIAN) >= 10) return true;
        if (!pick(4)) return false;
        Player p = P();
        if (goalB == null && !busyDig()) {
            if (inv.count(WATER_BUCKET) == 0) {
                if (inv.count(BUCKET) == 0 && !inv.make(BUCKET, 1)) { setStage(3); return false; }
                if (pl.getConfig().getBoolean("portal.assume-water-bucket", true)) { inv.take(BUCKET, 1); inv.add(WATER_BUCKET, 1); }
            }
            if (inv.count(WATER_BUCKET) > 0) {
                Block lava = findNearest(b -> b.getType() == LAVA && b.getBlockData() instanceof Levelled lv && lv.getLevel() == 0, 12, 8);
                if (lava != null) {
                    if (reach(lava)) {
                        lava.setType(OBSIDIAN);
                        lava.getWorld().playSound(lava.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 1f, 1f);
                        cancelAction();
                    }
                    return false;
                }
            }
        }
        workMine(S_OBS, P().getWorld().getMinHeight() + 10);
        return false;
    }

    static List<int[]> frameCells(int ox, int oy, int oz) {
        List<int[]> l = new ArrayList<>();
        for (int x = 1; x <= 2; x++) { l.add(new int[]{ox + x, oy - 1, oz}); l.add(new int[]{ox + x, oy + 3, oz}); }
        for (int y = 0; y <= 2; y++) { l.add(new int[]{ox, oy + y, oz}); l.add(new int[]{ox + 3, oy + y, oz}); }
        return l;
    }

    static void clearArea(World w, int ox, int oy, int oz) {
        Material floor = w.getEnvironment() == World.Environment.NETHER ? NETHERRACK : COBBLESTONE;
        for (int x = ox - 1; x <= ox + 4; x++) for (int z = oz - 2; z <= oz + 2; z++) {
            for (int y = oy; y <= oy + 4; y++) w.getBlockAt(x, y, z).setType(AIR, false);
            Block f = w.getBlockAt(x, oy - 1, z);
            if (!f.getType().isSolid()) f.setType(floor, false);
        }
    }

    static void light(World w, int ox, int oy, int oz) {
        for (int x = 1; x <= 2; x++) for (int y = 0; y <= 2; y++) {
            BlockData bd = Bukkit.createBlockData(NETHER_PORTAL);
            if (bd instanceof Orientable o) o.setAxis(Axis.X);
            w.getBlockAt(ox + x, oy + y, oz).setBlockData(bd, false);
        }
    }

    boolean sPortal(Player p) {
        if (portalBuilt) return true;
        if (inv.count(OBSIDIAN) < 10) { setStage(7); return false; }
        World w = p.getWorld();
        if (pO == null) {
            Location l = p.getLocation();
            pO = new Location(w, l.getBlockX() + 3, l.getBlockY(), l.getBlockZ());
            clearArea(w, pO.getBlockX(), pO.getBlockY(), pO.getBlockZ());
            pStep = 0;
        }
        int ox = pO.getBlockX(), oy = pO.getBlockY(), oz = pO.getBlockZ();
        Location stand = new Location(w, ox + 1.5, oy, oz + 2.5);
        if (p.getLocation().distanceSquared(stand) > 4) { go(stand); return false; }
        stopNav();
        if (t % 6 != 0) return false;
        List<int[]> cells = frameCells(ox, oy, oz);
        if (pStep < cells.size()) {
            int[] c = cells.get(pStep++);
            Block b = w.getBlockAt(c[0], c[1], c[2]);
            npc.faceLocation(b.getLocation().add(.5, .5, .5)); p.swingMainHand();
            b.setType(OBSIDIAN, false);
            w.playSound(b.getLocation(), Sound.BLOCK_STONE_PLACE, 1f, 1f);
            return false;
        }
        inv.take(OBSIDIAN, 10);
        light(w, ox, oy, oz);
        w.playSound(stand, Sound.ITEM_FLINTANDSTEEL_USE, 1f, 1f);
        portalLoc = new Location(w, ox + 1.5, oy, oz + .5);
        portalBuilt = true; pO = null;
        return true;
    }

    boolean sEnter(Player p) {
        if (isNether(p)) return true;
        if (!portalBuilt || portalLoc == null) { setStage(8); return false; }
        if (p.getWorld() != portalLoc.getWorld()) return false;
        if (p.getLocation().distanceSquared(portalLoc) > 1.5) { go(portalLoc); enterT = 0; return false; }
        if (enterT == 0) enterT = t;
        if (t - enterT >= 80) { travelNether(p); enterT = 0; }
        return false;
    }

    void travelNether(Player p) {
        World nw = null;
        for (World w : Bukkit.getWorlds()) if (w.getEnvironment() == World.Environment.NETHER) { nw = w; break; }
        if (nw == null) { say(fa ? "سرور ندر نداره!" : "no nether world!"); setStage(11); return; }
        int x = p.getLocation().getBlockX() / 8, z = p.getLocation().getBlockZ() / 8;
        nw.getChunkAt(x >> 4, z >> 4).load(true);
        int ty = -1;
        for (int y = 100; y >= 34; y--) {
            Block b = nw.getBlockAt(x, y, z);
            if (b.getType().isAir() && b.getRelative(0, 1, 0).getType().isAir() && b.getRelative(0, -1, 0).getType().isSolid()) { ty = y; break; }
        }
        if (ty < 0) ty = 70;
        clearArea(nw, x, ty, z);
        for (int[] c : frameCells(x, ty, z)) nw.getBlockAt(c[0], c[1], c[2]).setType(OBSIDIAN, false);
        light(nw, x, ty, z);
        netherPortal = new Location(nw, x + 1.5, ty, z + .5);
        Location dest = new Location(nw, x + 1.5, ty, z + 2.5);
        clearTickets(); cancelAction();
        npc.despawn();
        npc.spawn(dest);
        last = dest; equipDirty = true;
    }

    void leaveNether(Player p) {
        if (netherPortal == null || portalLoc == null) return;
        if (p.getLocation().distanceSquared(netherPortal) > 1.5) { go(netherPortal); enterT = 0; return; }
        if (enterT == 0) enterT = t;
        if (t - enterT >= 80) {
            enterT = 0; Location dest = portalLoc.clone().add(0, 0, 2);
            clearTickets(); npc.despawn(); npc.spawn(dest); last = dest; netherPortal = null; equipDirty = true;
        }
    }

    boolean sNetherite(Player p) {
        if (!isNether(p)) { setStage(9); return false; }
        if (!pick(4)) return false;
        int pieces = pl.getConfig().getInt("netherite.pieces", 2);
        if (nCrafted >= pieces) return true;
        if (inv.count(NETHERITE_INGOT) > 0) { upgrade(); nCrafted++; return false; }
        int scrap = inv.count(NETHERITE_SCRAP), debris = inv.count(ANCIENT_DEBRIS);
        if (debris > 0 && scrap + debris >= 4) { startSmelt(ANCIENT_DEBRIS, NETHERITE_SCRAP); return false; }
        if (scrap + debris < 4) { gather(S_DEBRIS, () -> inv.count(ANCIENT_DEBRIS) + inv.count(NETHERITE_SCRAP), 4, 15); return false; }
        if (inv.count(GOLD_INGOT) * 9 + inv.count(GOLD_NUGGET) < 36) {
            gather(S_GOLD, () -> inv.count(GOLD_NUGGET) + inv.count(GOLD_INGOT) * 9, 36, 28); return false;
        }
        inv.make(GOLD_INGOT, 4); inv.make(NETHERITE_INGOT, 1);
        return false;
    }

    void upgrade() {
        for (String k : UP) {
            Material d = Material.valueOf("DIAMOND_" + k), n = Material.valueOf("NETHERITE_" + k);
            if (inv.count(d) > 0) { inv.take(d, 1); inv.take(NETHERITE_INGOT, 1); inv.add(n, 1); equipDirty = true; return; }
        }
        inv.take(NETHERITE_INGOT, 1);
    }

    void idle(Player p) {
        if (isNether(p) && netherPortal != null) { leaveNether(p); return; }
        Location c = home != null && home.getWorld() == p.getWorld() ? home : p.getLocation();
        if (wander == null || t - wanderT > 300 || p.getLocation().distanceSquared(wander) < 4) {
            wander = c.clone().add(rnd.nextInt(17) - 8, 0, rnd.nextInt(17) - 8);
            wander.setY(wander.getWorld().getHighestBlockYAt(wander, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1);
            wanderT = t;
        }
        go(wander);
    }

    // ---------- smelting ----------
    boolean startSmelt(Material in, Material out) {
        int n = inv.count(in); Player p = P();
        if (n <= 0 || p == null || smelt != null) return false;
        if (inv.count(FURNACE) == 0 && !inv.make(FURNACE, 1)) return false;
        double slow = 1;
        int coal = (int) Math.ceil(n / 8.0), pk = (int) Math.ceil(n / 1.5);
        if (inv.count(COAL) >= coal) inv.take(COAL, coal);
        else if (inv.count(OAK_PLANKS) >= pk || inv.make(OAK_PLANKS, pk)) inv.take(OAK_PLANKS, pk);
        else slow = 3;
        Block base = p.getLocation().getBlock(), spot = null;
        for (BlockFace f : new BlockFace[]{BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST}) {
            Block b = base.getRelative(f);
            if (b.isPassable() && !b.isLiquid() && b.getRelative(BlockFace.DOWN).getType().isSolid()) { spot = b; break; }
        }
        if (spot == null) spot = base.getRelative(hx, 0, hz);
        spot.setType(FURNACE);
        inv.take(in, n); inv.take(FURNACE, 1);
        long dur = (long) (n * pl.getConfig().getInt("smelt-ticks-per-item", 20) * slow);
        smelt = new Job(in, out, n, t + dur, spot);
        stopNav();
        return true;
    }

    void smeltStep(Player p) {
        Job j = smelt;
        npc.faceLocation(j.spot().getLocation().add(.5, .5, .5));
        if (t % 8 == 0) j.spot().getWorld().spawnParticle(Particle.SMOKE, j.spot().getLocation().add(.5, 1.1, .5), 4, .1, .1, .1, .01);
        if (t >= j.end()) { j.spot().setType(AIR); inv.add(j.out(), j.n()); inv.add(FURNACE, 1); smelt = null; }
    }

    // ---------- gather / mine / dig ----------
    boolean gather(Set<Material> set, IntSupplier have, int need, int ty) {
        if (have.getAsInt() >= need) { cancelAction(); return true; }
        workMine(set, ty < SURF + 1 ? ty : Math.max(P().getWorld().getMinHeight() + 3, ty));
        return false;
    }

    void cancelActionPublic() { cancelAction(); }
    void cancelAction() { goalB = null; cur = null; q.clear(); mv = null; appr = null; apprFor = null; dig = false; prog = 0; stuckN = 0; }
    boolean busyDig() { return cur != null || !q.isEmpty() || mv != null; }

    void workMine(Set<Material> set, int ty) {
        Player p = P();
        if (goalSet != set) { cancelAction(); goalSet = set; }
        if (busyDig()) { actStep(p); return; }
        if (goalB != null) {
            if (!set.contains(goalB.getType())) { goalB = null; return; }
            if (reach(goalB)) { cur = goalB; prog = 0; goalB = null; }
            return;
        }
        if (t >= scanT) {
            scanT = t + 10;
            boolean logs = set == LOGS;
            int rh = ty == SURF ? (logs ? 24 : 16) : pl.getConfig().getInt("ore-sense-radius", 10);
            int rv = ty == SURF ? 10 : rh;
            Block b = findNearest(bb -> set.contains(bb.getType()) && (!logs || leavesNear(bb)), rh, rv);
            if (b != null) { goalB = b; appr = null; dig = false; stuckN = 0; return; }
        }
        explore(p, ty);
    }

    boolean leavesNear(Block b) {
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = 0; dy <= 3; dy++)
            if (Tag.LEAVES.isTagged(b.getRelative(dx, dy, dz).getType())) return true;
        return false;
    }

    Block findNearest(Predicate<Block> test, int rh, int rv) {
        Player p = P(); Location l = p.getLocation(); World w = l.getWorld();
        int bx = l.getBlockX(), by = l.getBlockY(), bz = l.getBlockZ();
        Block best = null; double bd = Double.MAX_VALUE;
        for (int x = -rh; x <= rh; x++) for (int z = -rh; z <= rh; z++) {
            if (!w.isChunkLoaded((bx + x) >> 4, (bz + z) >> 4)) continue;
            for (int y = -rv; y <= rv; y++) {
                int yy = by + y;
                if (yy < w.getMinHeight() || yy >= w.getMaxHeight()) continue;
                double d = x * x + z * z + y * y;
                if (d >= bd) continue;
                Block b = w.getBlockAt(bx + x, yy, bz + z);
                if (test.test(b)) { bd = d; best = b; }
            }
        }
        return best;
    }

    /** true when block is within mining reach; otherwise moves one step toward it */
    boolean reach(Block b) {
        Player p = P();
        Location eye = p.getEyeLocation(), c = b.getLocation().add(.5, .5, .5);
        if (eye.getWorld() != c.getWorld()) return false;
        if (eye.distance(c) <= 4.4) { stopNav(); return true; }
        if (!dig) {
            if (appr == null || apprFor == null || !apprFor.equals(b)) { appr = approachLoc(b); apprFor = b; stuckN = 0; }
            if (appr == null) dig = true;
            else {
                go(appr);
                Location now = p.getLocation();
                if (lastP != null && lastP.getWorld() == now.getWorld() && lastP.distanceSquared(now) < 0.04) stuckN++; else stuckN = 0;
                lastP = now;
                if (stuckN > 25) { dig = true; stopNav(); } else return false;
            }
        }
        planDig(b);
        return false;
    }

    Location approachLoc(Block b) {
        Location pl0 = P().getLocation(), best = null, c = b.getLocation().add(.5, .5, .5); double bd = 1e18;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) for (int dy = -4; dy <= 1; dy++) {
            Block s = b.getRelative(dx, dy, dz);
            if (!s.isPassable() || s.isLiquid()) continue;
            Block hd = s.getRelative(0, 1, 0);
            if (!hd.isPassable() || hd.isLiquid()) continue;
            if (!s.getRelative(0, -1, 0).getType().isSolid()) continue;
            Location sl = s.getLocation().add(.5, 0, .5);
            if (sl.clone().add(0, 1.62, 0).distance(c) > 4.0) continue;
            double d = sl.distanceSquared(pl0);
            if (d < bd) { bd = d; best = sl; }
        }
        return best;
    }

    void planDig(Block g) {
        Location me = P().getLocation();
        int x = me.getBlockX(), y = me.getBlockY(), z = me.getBlockZ();
        int dx = g.getX() - x, dz = g.getZ() - z, dy = g.getY() - y, sx = 0, sz = 0;
        if (dx != 0 && Math.abs(dx) >= Math.abs(dz)) sx = Integer.signum(dx);
        else if (dz != 0) sz = Integer.signum(dz);
        else { sx = hx; sz = hz; }
        int sy = dy <= -2 ? -1 : dy >= 2 ? 1 : 0;
        hx = sx; hz = sz;
        planStep(x, y, z, sx, sz, sy);
    }

    void tunnel(Player p, int ty) {
        Location me = p.getLocation(); int y = me.getBlockY();
        int sy = y > ty + 1 ? -1 : (y < ty - 1 ? 1 : 0);
        planStep(me.getBlockX(), y, me.getBlockZ(), hx, hz, sy);
        if (++digSteps % 40 == 0) { int o = hx; hx = -hz; hz = o; }
    }

    void planStep(int x, int y, int z, int sx, int sz, int sy) {
        World w = P().getWorld();
        int nx = x + sx, nz = z + sz, ny = y + sy;
        List<int[]> cells = new ArrayList<>();
        if (sy < 0) { cells.add(new int[]{nx, y + 1, nz}); cells.add(new int[]{nx, y, nz}); cells.add(new int[]{nx, y - 1, nz}); }
        else if (sy > 0) { cells.add(new int[]{x, y + 2, z}); cells.add(new int[]{nx, y + 1, nz}); cells.add(new int[]{nx, y + 2, nz}); }
        else { cells.add(new int[]{nx, y, nz}); cells.add(new int[]{nx, y + 1, nz}); }
        List<Block> todo = new ArrayList<>();
        for (int[] c : cells) {
            Block b = w.getBlockAt(c[0], c[1], c[2]);
            if (b.getType() == BEDROCK) { int o = hx; hx = -hz; hz = o; q.clear(); mv = null; return; }
            if (b.isLiquid()) { b.setType(COBBLESTONE); todo.add(b); }
            else if (!b.isPassable()) todo.add(b);
        }
        Block fl = w.getBlockAt(nx, ny - 1, nz);
        if (fl.isLiquid()) fl.setType(COBBLESTONE);
        q.addAll(todo);
        mv = new Location(w, nx + .5, ny, nz + .5); mvT = 0;
    }

    void explore(Player p, int ty) {
        if (ty == SURF) {
            int sy = surfY();
            if (p.getLocation().getBlockY() < sy - 3) { tunnel(p, sy); return; }
            if (wander == null || t - wanderT > 300 || p.getLocation().distanceSquared(wander) < 9) {
                double a = rnd.nextDouble() * Math.PI * 2, d = 14 + rnd.nextInt(14); World w = p.getWorld();
                int x = p.getLocation().getBlockX() + (int) (Math.cos(a) * d), z = p.getLocation().getBlockZ() + (int) (Math.sin(a) * d);
                int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
                Material under = w.getBlockAt(x, y - 1, z).getType();
                wanderT = t;
                if (under == WATER || under == LAVA) { wander = null; return; }
                wander = new Location(w, x + .5, y, z + .5);
            }
            if (wander != null) go(wander);
        } else tunnel(p, ty);
    }

    void actStep(Player p) {
        if (cur == null && !q.isEmpty()) { cur = q.poll(); prog = 0; }
        if (cur != null) { mineCur(p); return; }
        if (mv != null) mvStep(p);
    }

    void mvStep(Player p) {
        go(mv);
        Location l = p.getLocation();
        if (l.getWorld() == mv.getWorld() && l.distanceSquared(mv) < 1.5) { mv = null; mvT = 0; return; }
        if (++mvT > 20) { npc.teleport(mv, TeleportCause.PLUGIN); mv = null; mvT = 0; }
    }

    Material toolFor(Material m) {
        if (Tag.MINEABLE_PICKAXE.isTagged(m)) return inv.best("PICKAXE");
        if (Tag.MINEABLE_AXE.isTagged(m)) return inv.best("AXE");
        if (Tag.MINEABLE_SHOVEL.isTagged(m)) return inv.best("SHOVEL");
        return null;
    }

    double ticksFor(Block b, Material tool) {
        ItemStack it = tool == null ? new ItemStack(AIR) : new ItemStack(tool);
        BlockData bd = b.getBlockData();
        boolean pref = tool != null && bd.isPreferredTool(it);
        boolean harvest = !bd.requiresCorrectToolForDrops() || pref;
        double sp = pref ? switch (Inv.tier(tool)) { case 1 -> 2; case 2 -> 4; case 3 -> 6; case 4 -> 8; case 5 -> 9; default -> 1; } : 1;
        double ticks = b.getType().getHardness() * (harvest ? 30 : 100) / sp / Math.max(0.1, pl.getConfig().getDouble("mining-speed", 1.0));
        return Math.max(4, ticks);
    }

    void mineCur(Player p) {
        Block b = cur; Material m = b.getType();
        if (m.isAir() || b.isLiquid()) { cur = null; return; }
        if (m == BEDROCK || m.getHardness() < 0) { cur = null; q.clear(); mv = null; return; }
        for (BlockFace f : FACES) { Block n = b.getRelative(f); if (n.getType() == LAVA) n.setType(COBBLESTONE); }
        Location c = b.getLocation().add(.5, .5, .5);
        if (p.getEyeLocation().distance(c) > 5.2) { cur = null; q.clear(); mv = null; return; }
        Material tool = toolFor(m);
        hold(p, tool);
        npc.faceLocation(c);
        prog += 2;
        if (t % 6 == 0) {
            p.swingMainHand();
            BlockData bd = b.getBlockData();
            b.getWorld().spawnParticle(Particle.BLOCK, c, 6, .25, .25, .25, bd);
            b.getWorld().playSound(c, bd.getSoundGroup().getHitSound(), 0.6f, 0.8f);
        }
        if (prog >= ticksFor(b, tool)) finish(b, tool);
    }

    void finish(Block b, Material tool) {
        ItemStack it = tool == null ? new ItemStack(AIR) : new ItemStack(tool);
        Collection<ItemStack> drops = b.getDrops(it);
        BlockData bd = b.getBlockData();
        Location c = b.getLocation().add(.5, .5, .5);
        b.getWorld().playSound(c, bd.getSoundGroup().getBreakSound(), 1f, .9f);
        b.getWorld().spawnParticle(Particle.BLOCK, c, 20, .3, .3, .3, bd);
        for (ItemStack s : drops) inv.add(s.getType(), s.getAmount());
        b.setType(AIR);
        if (tool != null) use(tool);
        cur = null;
    }
}
