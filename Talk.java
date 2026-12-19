package dev.stevebot;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import java.util.*;

final class Talk {
    static final Random R = new Random();

    static boolean fa(String s) {
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (c >= 0x600 && c <= 0x6FF) return true; }
        return false;
    }

    static String line(SteveBotPlugin pl, String key, boolean fa) {
        List<String> l = pl.getConfig().getStringList("talk." + key + (fa ? "-fa" : "-en"));
        if (l.isEmpty()) l = pl.getConfig().getStringList("talk." + key + (fa ? "-en" : "-fa"));
        return l.isEmpty() ? "..." : l.get(R.nextInt(l.size()));
    }

    static void say(Bot b, String key) { b.say(line(b.pl, key, b.fa)); }

    static boolean has(String m, String... k) { for (String x : k) if (m.contains(x)) return true; return false; }

    /** main thread only */
    static void onChat(SteveBotPlugin pl, Player from, String msg) {
        if (!pl.getConfig().getBoolean("talk.enabled", true)) return;
        String m = msg.toLowerCase(Locale.ROOT);
        for (Bot b : new ArrayList<>(pl.bots.values())) {
            if (!(m.contains(b.name.toLowerCase(Locale.ROOT)) || has(m, "بات", "bot"))) continue;
            if (b.t - b.lastReplyT < 40) continue;
            boolean f = fa(msg);
            b.fa = f; b.lastReplyT = b.t;
            String r;
            if (has(m, "بیا", "come")) { b.comeTo(from, false); r = f ? "اومدم، اومدم!" : "on my way!"; }
            else if (has(m, "دنبالم", "دنبال من", "follow")) { b.comeTo(from, true); r = f ? "باشه، پشتتم!" : "following you!"; }
            else if (has(m, "وایسا", "بمون", "stay", "stop")) { b.stay = true; b.follow = null; r = f ? "اوکی، همینجا وایسادم." : "ok, staying put."; }
            else if (has(m, "ادامه", "برو سر کار", "کار کن", "resume", "work")) { b.stay = false; b.follow = null; r = f ? "برگشتم سر کار!" : "back to work!"; }
            else if (has(m, "چیکار", "چه کار", "status", "doing")) r = b.status();
            else if (has(m, "جوک", "joke", "بخندون")) r = line(pl, "jokes", f);
            else if (has(m, "سلام", "hi", "hello", "hey")) r = f ? "سلام " + from.getName() + "! چه خبر؟" : "hey " + from.getName() + "!";
            else if (has(m, "خوبی", "چطوری", "how are you")) r = f ? "عالی‌ام، فقط یکم گشنمه." : "doing great, a bit hungry.";
            else if (has(m, "کی هستی", "who are you", "اسمت")) r = f ? "من " + b.name + "ام، یه بازیکن واقعی... تقریباً!" : "I'm " + b.name + ", totally a real player.";
            else r = line(pl, "chat", f);
            final String out = r;
            Bukkit.getScheduler().runTaskLater(pl, () -> b.say(out), 20 + R.nextInt(40));
        }
    }
}
