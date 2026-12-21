package me.tbrk.uhc;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.*;

import static me.tbrk.uhc.TBRKUHC.mm;

/**
 * Scoreboard dan tab list. Semua teks, baris, dan urutan diatur di config.yml.
 * Hanya tampil untuk pemain yang sudah /uhc join (admin dan penonton bisa diatur).
 */
public final class BoardManager {

    private static final int MAX_LINES = 15;

    private final TBRKUHC plugin;
    private final Map<UUID, Scoreboard> boards = new HashMap<>();
    private final Set<UUID> tabSent = new HashSet<>();
    private final Map<UUID, String> adminView = new HashMap<>();
    private final Map<UUID, UUID> adminTarget = new HashMap<>();
    private TitleAnimator animator;
    private BukkitTask animTask, lineTask;

    public BoardManager(TBRKUHC plugin) {
        this.plugin = plugin;
    }

    // ---------- lifecycle ----------

    public void start() {
        stop();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("animation");
        if (s == null) s = plugin.getConfig().createSection("animation");
        animator = new TitleAnimator(s);

        int speed = Math.max(1, plugin.getConfig().getInt("animation.speed-ticks", 2));
        animTask = Bukkit.getScheduler().runTaskTimer(plugin, this::animate, 0L, speed);
        lineTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refresh, 0L, 20L);
    }

    public void stop() {
        if (animTask != null) animTask.cancel();
        if (lineTask != null) lineTask.cancel();
        animTask = lineTask = null;
        for (UUID u : boards.keySet()) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        }
        boards.clear();
        for (UUID u : tabSent) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
        }
        tabSent.clear();
    }

    public void reload() {
        start();
    }

    // ---------- API untuk command admin ----------

    public List<String> pages() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("scoreboard.admin.pages");
        return s == null ? new ArrayList<>() : new ArrayList<>(s.getKeys(false));
    }

    public String setView(UUID admin, String page) {
        if (page.equalsIgnoreCase("auto")) {
            adminView.remove(admin);
            return null;
        }
        for (String p : pages()) {
            if (p.equalsIgnoreCase(page)) {
                adminView.put(admin, p);
                return null;
            }
        }
        return "Halaman tidak ada. Pilih: " + String.join(", ", pages()) + ", auto";
    }

    public void setTarget(UUID admin, UUID target) {
        if (target == null) adminTarget.remove(admin);
        else adminTarget.put(admin, target);
    }

    // ---------- siapa yang melihat ----------

    private boolean viewer(Player p, String base) {
        FileConfiguration c = plugin.getConfig();
        Game g = plugin.game();
        UUID id = p.getUniqueId();
        if (g.isParticipant(id)) return true;
        if (g.isAdmin(id)) return c.getBoolean(base + ".show-to-admins", true);
        if (g.isSpectator(id)) return c.getBoolean(base + ".show-to-spectators", true);
        return false;
    }

    private boolean showBoard(Player p) {
        return plugin.game().isEnabled()
                && plugin.getConfig().getBoolean("scoreboard.enabled", true)
                && viewer(p, "scoreboard");
    }

    private boolean showTab(Player p) {
        return plugin.game().isEnabled()
                && plugin.getConfig().getBoolean("tab.enabled", true)
                && viewer(p, "tab");
    }

    // ---------- tab + judul beranimasi ----------

    private Component tabText(List<String> lines, Component title) {
        Component out = Component.empty();
        boolean first = true;
        for (String l : lines) {
            if (!first) out = out.append(Component.newline());
            first = false;
            out = out.append(l.equals("{title}") ? title : mm(l));
        }
        return out;
    }

    private void animate() {
        Component title = animator.next();
        FileConfiguration c = plugin.getConfig();
        Component header = tabText(c.getStringList("tab.header"), title);
        Component footer = tabText(c.getStringList("tab.footer"), title);

        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (showTab(p)) {
                p.sendPlayerListHeaderAndFooter(header, footer);
                tabSent.add(id);
            } else if (tabSent.remove(id)) {
                p.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
            }

            Scoreboard sb = boards.get(id);
            if (sb != null) {
                Objective o = sb.getObjective("uhc");
                if (o != null) o.displayName(title);
            }
        }
    }

    // ---------- scoreboard ----------

    private void refresh() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (!showBoard(p)) {
                if (boards.remove(id) != null) {
                    p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
                }
                continue;
            }
            Scoreboard sb = boards.computeIfAbsent(id, k -> create());
            if (p.getScoreboard() != sb) p.setScoreboard(sb);
            update(sb, lines(p));
        }
        boards.keySet().removeIf(u -> Bukkit.getPlayer(u) == null);
    }

    private Scoreboard create() {
        Scoreboard sb = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective o = sb.registerNewObjective("uhc", Criteria.DUMMY, animator.next());
        o.setDisplaySlot(DisplaySlot.SIDEBAR);
        for (int i = 0; i < MAX_LINES; i++) {
            Team t = sb.registerNewTeam("l" + i);
            t.addEntry(entry(i));
        }
        return sb;
    }

    private static String entry(int i) {
        return "§" + Integer.toHexString(i) + "§r";
    }

    private void update(Scoreboard sb, List<Component> lines) {
        Objective o = sb.getObjective("uhc");
        if (o == null) return;
        for (int i = 0; i < MAX_LINES; i++) {
            if (i < lines.size()) {
                Team t = sb.getTeam("l" + i);
                if (t != null) t.prefix(lines.get(i));
                o.getScore(entry(i)).setScore(MAX_LINES - i);
            } else {
                sb.resetScores(entry(i));
            }
        }
    }

    // ---------- isi baris ----------

    private String resolvePage(Player p) {
        List<String> pages = pages();
        if (pages.isEmpty()) return "game";
        String forced = adminView.get(p.getUniqueId());
        if (forced != null && pages.contains(forced)) return forced;
        int rotate = Math.max(1, plugin.getConfig().getInt("scoreboard.admin.rotate-seconds", 8));
        long slot = (System.currentTimeMillis() / 1000L) / rotate;
        return pages.get((int) (slot % pages.size()));
    }

    private List<Component> lines(Player p) {
        Game g = plugin.game();
        FileConfiguration c = plugin.getConfig();
        boolean admin = g.isAdmin(p.getUniqueId());

        List<String> template;
        if (g.getPhase() == Game.Phase.LOBBY) {
            template = c.getStringList("scoreboard.lobby");
        } else if (admin) {
            template = c.getStringList("scoreboard.admin.pages." + resolvePage(p));
        } else {
            template = c.getStringList("scoreboard.player");
        }

        Map<String, String> ph = placeholders(p, admin);
        List<Component> out = new ArrayList<>();
        for (String line : template) {
            if (out.size() >= MAX_LINES) break;
            if (line.startsWith("{list:")) {
                expandList(line.trim(), out);
                continue;
            }
            if (!g.isTeamMode() && (line.contains("{teams}") || line.contains("{team}"))) continue;
            String text = apply(line, ph);
            out.add(text.isEmpty() ? Component.text(" ") : mm(text));
        }
        return out;
    }

    private String apply(String line, Map<String, String> ph) {
        String out = line;
        for (Map.Entry<String, String> e : ph.entrySet()) {
            out = out.replace("{" + e.getKey() + "}", e.getValue());
        }
        return out;
    }

    private Player resolveTarget(Player admin) {
        Game g = plugin.game();
        UUID manual = adminTarget.get(admin.getUniqueId());
        Player t = manual != null ? Bukkit.getPlayer(manual) : null;
        if (t == null && admin.getSpectatorTarget() instanceof Player sp) t = sp;
        if (t != null && !g.isParticipant(t.getUniqueId())) t = null;
        return t;
    }

    private Map<String, String> placeholders(Player p, boolean admin) {
        Game g = plugin.game();
        FileConfiguration c = plugin.getConfig();
        UUID id = p.getUniqueId();
        Map<String, String> ph = new HashMap<>();

        World w = g.gameWorld();
        ph.put("border", w == null ? "-" : "±" + (int) (w.getWorldBorder().getSize() / 2));
        ph.put("alive", String.valueOf(g.aliveCount()));
        ph.put("teams", String.valueOf(g.aliveTeamCount()));
        ph.put("players", String.valueOf(g.participants().size()));
        ph.put("mode", g.isTeamMode() ? "Team (maks " + c.getInt("team-size", 4) + ")" : "Solo");
        ph.put("phase", g.phaseName());
        ph.put("kills", String.valueOf(g.kills(id)));
        Role role = plugin.roles().get(id);
        ph.put("role", role == null ? "-" : role.display);
        Integer tid = g.teamIdOf(id);
        ph.put("team", tid == null ? "-" : "#" + tid);
        ph.put("timer", Game.fmt(g.getElapsed()) + (g.isPaused() ? " &e(Pause)" : ""));

        // PvP
        String pvp;
        if (g.getPhase() != Game.Phase.RUNNING) {
            pvp = c.getString("scoreboard.text.pvp-idle", "&cOFF");
        } else if (g.isGrace()) {
            pvp = c.getString("scoreboard.text.pvp-off", "&cOFF &7({time})")
                    .replace("{time}", Game.fmt(g.graceRemaining()));
        } else {
            pvp = c.getString("scoreboard.text.pvp-active", "&aACTIVE");
        }
        ph.put("pvp", pvp);

        // Deathmatch
        String dm = g.isDeathmatch()
                ? c.getString("scoreboard.text.deathmatch-active", "&cACTIVE")
                : c.getString("scoreboard.text.deathmatch-wait", "&f{time}")
                        .replace("{time}", Game.fmt(g.deathmatchRemaining()));
        ph.put("deathmatch", dm);

        // Target (admin)
        Player t = admin ? resolveTarget(p) : null;
        if (t == null) {
            for (String k : List.of("target", "target-hp", "target-kills", "target-role", "target-team",
                    "target-dist", "target-xyz")) {
                ph.put(k, "-");
            }
        } else {
            UUID tid2 = t.getUniqueId();
            ph.put("target", TBRKUHC.esc(t.getName()));
            ph.put("target-hp", (int) Math.ceil(t.getHealth()) + "/20");
            ph.put("target-kills", String.valueOf(g.kills(tid2)));
            Role tr = plugin.roles().get(tid2);
            ph.put("target-role", tr == null ? "-" : tr.display);
            Integer tt = g.teamIdOf(tid2);
            ph.put("target-team", tt == null ? "-" : "#" + tt);
            ph.put("target-dist", t.getWorld().equals(p.getWorld())
                    ? (int) p.getLocation().distance(t.getLocation()) + "m" : "-");
            ph.put("target-xyz", t.getLocation().getBlockX() + " " + t.getLocation().getBlockY()
                    + " " + t.getLocation().getBlockZ());
        }
        return ph;
    }

    private void expandList(String token, List<Component> out) {
        Game g = plugin.game();
        switch (token) {
            case "{list:kills}" -> {
                for (Map.Entry<UUID, Integer> e : g.killBoard()) {
                    if (out.size() >= MAX_LINES) break;
                    String color = g.isAlive(e.getKey()) ? "&f" : "&8";
                    Integer tid = g.isTeamMode() ? g.teamIdOf(e.getKey()) : null;
                    String tag = tid != null ? "&7[T" + tid + "] " : "";
                    out.add(mm(tag + color + TBRKUHC.esc(g.name(e.getKey())) + "&7: &e" + e.getValue()));
                }
            }
            case "{list:players}" -> {
                for (UUID u : g.participants()) {
                    if (out.size() >= MAX_LINES) break;
                    String name = TBRKUHC.esc(g.name(u));
                    if (!g.isAlive(u)) {
                        out.add(mm("&8" + name + " &7(mati)"));
                        continue;
                    }
                    Player pl = Bukkit.getPlayer(u);
                    String hp = pl == null ? "-" : String.valueOf((int) Math.ceil(pl.getHealth()));
                    Role r = plugin.roles().get(u);
                    out.add(mm("&f" + name + " &7HP &c" + hp + " &7" + (r == null ? "" : r.display)));
                }
            }
            case "{list:teams}" -> {
                for (TeamManager.UTeam t : plugin.teams().all()) {
                    if (out.size() >= MAX_LINES) break;
                    int alive = 0, kills = 0;
                    for (UUID u : t.members) {
                        if (g.isAlive(u)) alive++;
                        kills += g.kills(u);
                    }
                    out.add(mm("&eT" + t.id + " &f" + alive + "/" + t.members.size() + " &7kills &e" + kills));
                }
            }
            default -> { }
        }
    }
}
