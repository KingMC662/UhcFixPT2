package me.tbrk.uhc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.*;

public final class Game {

    public enum Phase { LOBBY, STARTING, RUNNING, ENDING }


    private static final Set<Material> UNSAFE = EnumSet.of(
            Material.CACTUS, Material.MAGMA_BLOCK, Material.CAMPFIRE, Material.SOUL_CAMPFIRE,
            Material.SWEET_BERRY_BUSH, Material.POWDER_SNOW);

    private final TBRKUHC plugin;
    private final Random random = new Random();

    private final Set<UUID> participants = new LinkedHashSet<>();
    private final Set<UUID> alive = new HashSet<>();
    private final Set<UUID> admins = new HashSet<>();
    private final Set<UUID> spectators = new HashSet<>();
    private final Map<UUID, Integer> kills = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<UUID, Location> deathLocs = new HashMap<>();

    private Phase phase = Phase.LOBBY;
    private int elapsed;
    private boolean shrinking;
    private boolean deathmatch;
    private boolean graceDone;
    private int shrinkStart;
    private boolean paused;
    private final Set<UUID> frozen = new HashSet<>();
    private BukkitTask tickTask, startTask, endTask, celebrationTask;

    public Game(TBRKUHC plugin) {
        this.plugin = plugin;
    }

    private FileConfiguration cfg() { return plugin.getConfig(); }

    private int mins(String key) { return Math.max(1, cfg().getInt(key, 1)); }

    // ---------- accessors ----------

    public Phase getPhase() { return phase; }
    public int getElapsed() { return elapsed; }
    public boolean isRunning() { return phase == Phase.RUNNING; }
    public boolean isPaused() { return paused; }
    public boolean isFrozen(UUID id) { return frozen.contains(id); }
    public boolean isTeamMode() { return "team".equalsIgnoreCase(cfg().getString("mode", "team")); }
    public boolean isParticipant(UUID id) { return participants.contains(id); }
    public boolean isAlive(UUID id) { return alive.contains(id); }
    public boolean isAdmin(UUID id) { return admins.contains(id); }
    public Set<UUID> participants() { return Collections.unmodifiableSet(participants); }
    public int kills(UUID id) { return kills.getOrDefault(id, 0); }
    public String name(UUID id) { return names.getOrDefault(id, "?"); }
    public Location deathLoc(UUID id) { return deathLocs.get(id); }
    public int aliveCount() { return alive.size(); }

    public boolean isDeadParticipant(UUID id) {
        return (phase == Phase.RUNNING || phase == Phase.ENDING) && participants.contains(id) && !alive.contains(id);
    }

    public boolean isGrace() {
        return phase == Phase.RUNNING && elapsed < mins("times.grace") * 60;
    }

    public boolean isDeathmatch() { return deathmatch; }

    public int deathmatchRemaining() {
        return Math.max(0, mins("times.deathmatch") * 60 - elapsed);
    }

    public int graceRemaining() {
        return Math.max(0, mins("times.grace") * 60 - elapsed);
    }

    public boolean isSpectator(UUID id) { return spectators.contains(id); }

    public boolean isEnabled() { return cfg().getBoolean("enabled", false); }

    public World gameWorld() { return Bukkit.getWorld(cfg().getString("world", "world")); }

    public Location lobby() {
        ConfigurationSection s = cfg().getConfigurationSection("lobby");
        if (s != null) {
            World w = Bukkit.getWorld(s.getString("world", "world"));
            if (w != null) {
                return new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
                        (float) s.getDouble("yaw"), (float) s.getDouble("pitch"));
            }
        }
        return Bukkit.getWorlds().get(0).getSpawnLocation();
    }

    public void setLobby(Location l) {
        cfg().set("lobby.world", l.getWorld().getName());
        cfg().set("lobby.x", l.getX());
        cfg().set("lobby.y", l.getY());
        cfg().set("lobby.z", l.getZ());
        cfg().set("lobby.yaw", l.getYaw());
        cfg().set("lobby.pitch", l.getPitch());
        plugin.saveConfig();
    }

    public int aliveTeamCount() {
        Set<String> units = new HashSet<>();
        for (UUID u : alive) units.add(unitKey(u));
        return units.size();
    }

    public boolean sameTeam(UUID a, UUID b) {
        if (!isTeamMode()) return false;
        TeamManager.UTeam ta = plugin.teams().get(a);
        return ta != null && ta == plugin.teams().get(b);
    }

    public Integer teamIdOf(UUID id) {
        TeamManager.UTeam t = plugin.teams().get(id);
        return t == null ? null : t.id;
    }

    /** Daftar kills semua pemain, terbanyak dulu. */
    public List<Map.Entry<UUID, Integer>> killBoard() {
        List<Map.Entry<UUID, Integer>> list = new ArrayList<>();
        for (UUID u : participants) list.add(Map.entry(u, kills(u)));
        list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return list;
    }

    private String unitKey(UUID id) {
        if (isTeamMode()) {
            TeamManager.UTeam t = plugin.teams().get(id);
            if (t != null) return "t" + t.id;
        }
        return "p" + id;
    }

    // ---------- join / leave ----------

    public String join(Player p) {
        UUID id = p.getUniqueId();
        if (!isEnabled()) return "UHC sedang dimatikan.";
        if (!plugin.worlds().isReady()) return "Arena sedang dipersiapkan, coba lagi sebentar.";
        if (phase != Phase.LOBBY) return "Game sedang berjalan.";
        if (admins.contains(id)) return "Matikan mode admin dulu (/uhc admin).";
        if (!participants.add(id)) return "Kamu sudah join.";
        names.put(id, p.getName());
        kills.put(id, 0);
        plugin.joinItem().remove(p);
        if (cfg().getBoolean("restore-inventory", true)) plugin.inventories().save(p);
        resetPlayer(p);
        p.teleport(lobby());
        plugin.roles().giveSelector(p);
        plugin.teamUi().refresh(id);
        return null;
    }

    /** Admin toggle: bisa kapan saja, tanpa /uhc leave dan tanpa menunggu game selesai. */
    public String toggleAdmin(Player p) {
        UUID id = p.getUniqueId();

        if (admins.remove(id)) {
            if (phase == Phase.LOBBY) {
                p.setGameMode(GameMode.SURVIVAL);
                removeNightVision(p);
                plugin.joinItem().refresh(p);
                p.sendMessage(plugin.prefixed("<yellow>Mode admin: <red>OFF <gray>(kamu bisa /uhc join lagi)"));
            } else {
                spectators.add(id);
                p.setGameMode(GameMode.SPECTATOR);
                p.sendMessage(plugin.prefixed("<yellow>Mode admin: <red>OFF <gray>(jadi penonton sampai game selesai)"));
            }
            return null;
        }

        boolean wasPlayer = participants.contains(id);
        if (wasPlayer) {
            removeParticipant(p, cfg().getBoolean("admin.drop-items-on-switch", true));
            restoreInv(p, false);
        }
        spectators.remove(id);
        admins.add(id);
        p.setGameMode(GameMode.SPECTATOR);
        plugin.joinItem().remove(p);
        if (phase != Phase.LOBBY) applyNightVisionSpectator(p);
        p.sendMessage(plugin.prefixed("<yellow>Mode admin: <green>ON"
                + (wasPlayer ? " <gray>(kamu dikeluarkan dari daftar pemain)" : "")));
        return null;
    }

    /** Hapus pemain dari game tanpa dihitung mati (tanpa kill dan tanpa pengumuman). */
    public void removeParticipant(Player p, boolean drop) {
        UUID id = p.getUniqueId();
        boolean wasAlive = alive.contains(id);

        if (wasAlive && drop && phase != Phase.LOBBY) {
            Location loc = p.getLocation();
            for (ItemStack i : p.getInventory().getContents()) {
                if (i != null && i.getType() != Material.AIR && !plugin.roles().isSelector(i)) {
                    loc.getWorld().dropItemNaturally(loc, i);
                }
            }
            p.getInventory().clear();
        }

        alive.remove(id);
        participants.remove(id);
        plugin.teams().leave(id);
        kills.remove(id);
        frozen.remove(id);
        plugin.roles().remove(id);
        plugin.roles().removeSelector(p);
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.removePotionEffect(PotionEffectType.JUMP_BOOST);
        removeNightVision(p);

        if (wasAlive) checkWin();
    }

    public void handleJoin(Player p) {
        UUID id = p.getUniqueId();
        if (isEnabled()) plugin.recipes().discover(p);
        // pulihkan barang yang tertinggal (misalnya setelah crash atau game selesai saat pemain offline)
        if (!participants.contains(id) && plugin.inventories().has(id)) returnToLobby(p);
        plugin.joinItem().refresh(p);
        if (phase == Phase.LOBBY) return;

        // game sedang berlangsung: semua yang bukan pemain hidup jadi spectator
        if (admins.contains(id)) {
            p.setGameMode(GameMode.SPECTATOR);
            applyNightVisionSpectator(p);
            return;
        }
        if (alive.contains(id)) return;

        boolean eliminated = participants.contains(id);
        if (!eliminated) spectators.add(id);
        p.setGameMode(GameMode.SPECTATOR);
        applyNightVisionSpectator(p);
        Location l = deathLocs.get(id);
        p.teleport(l != null ? l : spectatorSpawn());
        p.sendMessage(plugin.prefixed(eliminated
                ? "<red>Kamu sudah tereliminasi dari game ini. Kamu menonton sebagai spectator."
                : "<yellow>UHC sedang berlangsung. Kamu menonton sebagai spectator."));
    }

    public void handleQuit(Player p) {
        UUID id = p.getUniqueId();
        if (phase == Phase.LOBBY) {
            if (participants.remove(id)) {
                plugin.teams().leave(id);
                kills.remove(id);
                plugin.roles().remove(id);
            }
            plugin.teamChat().remove(id);
            return;
        }
        if (!alive.contains(id)) return;

        Location loc = p.getLocation();
        if (phase == Phase.RUNNING) {
            for (ItemStack i : p.getInventory().getContents()) {
                if (i != null && i.getType() != Material.AIR
                        && !plugin.roles().isSelector(i) && !plugin.teamUi().isTeamItem(i)) {
                    loc.getWorld().dropItemNaturally(loc, i);
                }
            }
            p.getInventory().clear();
        }
        String name = TBRKUHC.esc(p.getName());
        plugin.broadcast("<red>" + name + " <gray>keluar dan tereliminasi.");
        TeamManager.UTeam team = plugin.teams().get(id);
        if (team != null) plugin.teams().notifyTeam(team, "<red>" + name + " keluar dari game dan tereliminasi.");
        plugin.teamChat().remove(id);
        handleDeath(p, null, loc);
    }

    // ---------- start ----------

    public String start() {
        if (phase != Phase.LOBBY) return "Game sudah berjalan.";
        participants.removeIf(u -> Bukkit.getPlayer(u) == null);
        int min = cfg().getInt("min-players", 2);
        if (participants.size() < min) return "Pemain kurang (minimal " + min + ").";
        World w = gameWorld();
        if (w == null) return "World game tidak ditemukan (cek 'world' di config.yml).";
        if (!plugin.worlds().isReady()) return "Arena sedang dipersiapkan.";

        phase = Phase.STARTING;
        elapsed = 0;
        shrinking = false;
        deathmatch = false;
        graceDone = false;
        paused = false;
        frozen.clear();
        alive.clear();
        alive.addAll(participants);
        deathLocs.clear();
        for (UUID u : participants) kills.put(u, 0);

        plugin.joinItem().refreshAll();
        for (Player other : Bukkit.getOnlinePlayers()) {
            UUID oid = other.getUniqueId();
            if (participants.contains(oid) || admins.contains(oid)) continue;
            spectators.add(oid);
            other.setGameMode(GameMode.SPECTATOR);
            other.teleport(spectatorSpawn());
        }

        WorldBorder b = w.getWorldBorder();
        Location arena = arenaCenter();
        b.setCenter(arena.getX(), arena.getZ());
        plugin.worlds().applySettings(w);
        b.setSize(cfg().getDouble("border.start-size", 2000));
        b.setDamageAmount(cfg().getDouble("border.damage", 1.0));
        b.setDamageBuffer(cfg().getDouble("border.damage-buffer", 2.0));
        w.setTime(1000);
        w.setStorm(false);

        Map<String, List<Player>> groups = new LinkedHashMap<>();
        for (UUID u : participants) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) groups.computeIfAbsent(unitKey(u), k -> new ArrayList<>()).add(p);
        }

        int countdown = Math.max(1, cfg().getInt("scatter.countdown-seconds", 5));
        int freezeTicks = (countdown + 3) * 20;
        List<Location> used = new ArrayList<>();
        List<Location> fixed = fixedSpawns(w);
        Collections.shuffle(fixed, random);
        int groupIndex = 0;

        for (List<Player> group : groups.values()) {
            Location base = groupIndex < fixed.size() ? fixed.get(groupIndex) : findSpot(w, used);
            groupIndex++;
            used.add(base);
            for (Player p : group) {
                resetPlayer(p);
                p.teleport(nearby(w, base));
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, freezeTicks, 255, false, false, false));
                p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, freezeTicks, 128, false, false, false));
            }
        }

        plugin.broadcast("<yellow>Semua pemain di-scatter! Game mulai sebentar lagi...");
        soundAll("countdown-start", "block.note_block.bell", 1f);

        int[] left = {countdown};
        startTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (phase != Phase.STARTING) {
                    cancel();
                    return;
                }
                if (left[0] <= 0) {
                    cancel();
                    begin();
                    return;
                }
                Title t = Title.title(
                        Component.text(String.valueOf(left[0]), NamedTextColor.RED),
                        Component.text("Bersiap!", NamedTextColor.GRAY),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(100)));
                for (UUID u : participants) {
                    Player p = Bukkit.getPlayer(u);
                    if (p == null) continue;
                    p.showTitle(t);
                    plugin.sound(p, "countdown-tick", "block.note_block.hat", 1f + (countdown - left[0]) * 0.1f);
                }
                left[0]--;
            }
        }.runTaskTimer(plugin, 20L, 20L);
        return null;
    }

    private void begin() {
        alive.removeIf(u -> Bukkit.getPlayer(u) == null);
        phase = Phase.RUNNING;
        elapsed = 0;

        int heads = cfg().getInt("golden-head.start-amount", 3);
        Title t = Title.title(
                Component.text("UHC DIMULAI!", NamedTextColor.RED),
                Component.text("Semoga beruntung", NamedTextColor.GRAY));

        for (UUID u : alive) {
            Player p = Bukkit.getPlayer(u);
            if (p == null) continue;
            p.removePotionEffect(PotionEffectType.SLOWNESS);
            p.removePotionEffect(PotionEffectType.JUMP_BOOST);
            applyNightVision(p);
            plugin.teamUi().refresh(u);
            plugin.roles().giveKit(p);
            if (heads > 0) {
                p.getInventory().addItem(GoldenHead.create(plugin, heads)).values()
                        .forEach(i -> p.getWorld().dropItem(p.getLocation(), i));
            }
            p.showTitle(t);
            plugin.sound(p, "game-start", "entity.player.levelup", 1f);
        }
        for (UUID u : new HashSet<>(everyone())) {
            if (alive.contains(u)) continue;
            Player sp = Bukkit.getPlayer(u);
            if (sp != null) applyNightVisionSpectator(sp);
        }
        plugin.broadcast("<green>UHC dimulai! PvP aktif dan border menyusut setelah <white>" + mins("times.grace") + " menit<green>.");

        tickTask = new BukkitRunnable() {
            @Override
            public void run() {
                tick();
            }
        }.runTaskTimer(plugin, 20L, 20L);
        checkWin();
    }

    // ---------- tick ----------

    private void tick() {
        if (phase != Phase.RUNNING || paused) return;
        elapsed++;
        World w = gameWorld();
        if (w == null) return;
        WorldBorder b = w.getWorldBorder();
        double finalSize = cfg().getDouble("border.final-size", 100);

        int grace = mins("times.grace") * 60;
        int dm = mins("times.deathmatch") * 60;

        if (!graceDone && grace > 60 && elapsed == grace - 60) {
            plugin.broadcast("<yellow>PvP aktif dan border mulai menyusut dalam <white>1 menit<yellow>!");
        }

        if (!graceDone && elapsed >= grace) {
            graceDone = true;
            plugin.broadcast("<red><bold>PVP AKTIF!</bold> <gray>Grace period selesai.");
            if (cfg().getBoolean("announcement.pvp-on.enabled", true)) {
                titleAll(cfg().getString("announcement.pvp-on.title", "<red><bold>PVP AKTIF!"),
                        cfg().getString("announcement.pvp-on.subtitle", "<gray>Grace period selesai"),
                        cfg().getInt("announcement.pvp-on.seconds", 4));
            }
            soundAll("pvp-on", "entity.ender_dragon.growl", 1f);
            if (!shrinking) startShrink(b, finalSize);
        }

        if (!deathmatch && elapsed >= dm) {
            deathmatch = true;
            plugin.broadcast("<dark_red><bold>DEATHMATCH!</bold> <gray>Tidak ada tempat bersembunyi lagi.");
            if (b.getSize() > finalSize + 1) b.setSize(finalSize, 30);
            if (cfg().getBoolean("deathmatch.teleport", true)) teleportToDeathmatch(w, finalSize);
        }
    }

    private void startShrink(WorldBorder b, double finalSize) {
        shrinking = true;
        shrinkStart = elapsed;
        b.setSize(finalSize, Math.max(1, mins("times.border-duration") * 60L));
        plugin.broadcast("<red><bold>Border mulai menyusut!</bold> <gray>Ukuran akhir: <white>" + (int) finalSize);
    }

    public String phaseName() {
        return switch (phase) {
            case LOBBY -> "Lobby";
            case STARTING -> "Scatter";
            case ENDING -> "Selesai";
            case RUNNING -> {
                if (paused) yield "Pause";
                if (deathmatch) yield "Deathmatch";
                if (shrinking) yield "Border menyempit";
                if (isGrace()) yield "Grace period";
                yield "PvP";
            }
        };
    }

    public String nextInfo() {
        if (phase != Phase.RUNNING) return "-";
        int grace = mins("times.grace") * 60;
        int dm = mins("times.deathmatch") * 60;
        if (elapsed < grace) return "PvP dan border dalam " + fmt(grace - elapsed);
        if (!deathmatch) return "Deathmatch dalam " + fmt(Math.max(0, dm - elapsed));
        return "-";
    }

    public static String fmt(int sec) {
        int h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%02d:%02d", m, s);
    }

    // ---------- death / win ----------

    public void handleDeath(Player victim, Player killer, Location loc) {
        UUID id = victim.getUniqueId();
        if (!alive.remove(id)) return;
        deathLocs.put(id, loc);
        if (killer != null && !killer.getUniqueId().equals(id) && participants.contains(killer.getUniqueId())) {
            kills.merge(killer.getUniqueId(), 1, Integer::sum);
        }
        checkWin();
    }

    private void checkWin() {
        if (phase != Phase.RUNNING) return;
        Set<String> units = new HashSet<>();
        for (UUID u : alive) units.add(unitKey(u));
        if (units.size() > 1) return;

        if (units.isEmpty()) {
            end("<yellow>Seri! Tidak ada pemenang.");
            return;
        }
        StringJoiner sj = new StringJoiner(", ");
        for (UUID u : alive) sj.add(TBRKUHC.esc(name(u)));
        end("<gold><bold>PEMENANG:</bold> <white>" + sj);
    }

    private void end(String winnerMini) {
        if (phase == Phase.ENDING || phase == Phase.LOBBY) return;
        phase = Phase.ENDING;
        cancelTasks();

        plugin.broadcast(winnerMini);
        Title t = Title.title(TBRKUHC.mm("<gold><bold>GAME SELESAI"), TBRKUHC.mm(winnerMini));
        for (UUID u : everyone()) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.showTitle(t);
        }
        soundAll("game-end", "entity.ender_dragon.growl", 1f);
        long delay = Math.max(1, cfg().getInt("end-delay-seconds", 10)) * 20L;
        startCelebration(delay);
        endTask = Bukkit.getScheduler().runTaskLater(plugin, this::finish, delay);
    }

    public String stop() {
        if (phase == Phase.LOBBY) return "Tidak ada game yang berjalan.";
        cancelTasks();
        plugin.broadcast("<red>Game dihentikan oleh admin.");
        finish();
        return null;
    }

    private Set<UUID> everyone() {
        Set<UUID> all = new HashSet<>(participants);
        all.addAll(admins);
        all.addAll(spectators);
        return all;
    }

    private void finish() {
        cancelTasks();
        World w = gameWorld();
        if (w != null) w.getWorldBorder().reset();
        Location lobby = lobby();
        for (UUID u : everyone()) {
            Player p = Bukkit.getPlayer(u);
            if (p == null) continue;
            if (participants.contains(u)) {
                returnToLobby(p);
            } else {
                p.setGameMode(GameMode.SURVIVAL);
                removeNightVision(p);
                p.teleport(lobby);
            }
        }
        participants.clear();
        alive.clear();
        admins.clear();
        spectators.clear();
        kills.clear();
        deathLocs.clear();
        names.clear();
        plugin.teams().clear();
        plugin.roles().clear();
        frozen.clear();
        paused = false;
        graceDone = false;
        phase = Phase.LOBBY;
        elapsed = 0;
        shrinking = false;
        deathmatch = false;
        plugin.teamChat().clear();
        plugin.joinItem().refreshAll();
        Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.worlds().rebuild(), 20L);
    }

    private void cancelTasks() {
        if (tickTask != null) tickTask.cancel();
        if (startTask != null) startTask.cancel();
        if (endTask != null) endTask.cancel();
        if (celebrationTask != null) celebrationTask.cancel();
        tickTask = startTask = endTask = celebrationTask = null;
    }

    public void shutdown() {
        cancelTasks();
        if (phase != Phase.LOBBY) {
            World w = gameWorld();
            if (w != null) w.getWorldBorder().reset();
        }
    }

    // ---------- on/off, inventory, pengumuman ----------

    public String enable() {
        if (isEnabled()) return "UHC sudah ON.";
        cfg().set("enabled", true);
        plugin.saveConfig();
        plugin.recipes().register();
        plugin.joinItem().refreshAll();
        return null;
    }

    public String disable() {
        if (!isEnabled()) return "UHC sudah OFF.";
        if (phase != Phase.LOBBY) stop();
        for (UUID u : new ArrayList<>(participants)) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) {
                removeParticipant(p, false);
                restoreInv(p, true);
            } else {
                participants.remove(u);
                plugin.teams().leave(u);
                kills.remove(u);
                plugin.roles().remove(u);
            }
        }
        cfg().set("enabled", false);
        plugin.saveConfig();
        plugin.recipes().unregister();
        plugin.joinItem().refreshAll();
        return null;
    }

    /** Kembalikan barang asli pemain; kalau tidak ada simpanan, reset biasa. */
    private void restoreInv(Player p, boolean teleport) {
        if (cfg().getBoolean("restore-inventory", true) && plugin.inventories().restore(p, teleport)) return;
        resetPlayer(p);
        if (teleport) p.teleport(lobby());
    }

    public void titleAll(String title, String sub, int seconds) {
        Title t = Title.title(TBRKUHC.mm(title), TBRKUHC.mm(sub),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(Math.max(1, seconds)), Duration.ofMillis(800)));
        for (UUID u : everyone()) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.showTitle(t);
        }
    }

    public void soundAll(String name, String def, float pitch) {
        for (UUID u : everyone()) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) plugin.sound(p, name, def, pitch);
        }
    }

    /** /uhc announcement: judul di tengah layar untuk semua peserta. */
    public void announce(String msg) {
        titleAll(msg, "", cfg().getInt("announcement.title-seconds", 4));
        Component line = plugin.prefixed(msg);
        for (UUID u : everyone()) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.sendMessage(line);
        }
        soundAll("announcement", "block.note_block.pling", 1f);
    }

    // ---------- fitur admin ----------

    public String pause() {
        if (phase != Phase.RUNNING) return "Game tidak sedang berjalan.";
        if (paused) return "Game sudah di-pause.";
        paused = true;
        World w = gameWorld();
        if (w != null) w.getWorldBorder().setSize(w.getWorldBorder().getSize());
        for (UUID u : alive) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) applyFreeze(p);
        }
        plugin.broadcast("<yellow>Game di-pause oleh admin.");
        return null;
    }

    public String resume() {
        if (phase != Phase.RUNNING) return "Game tidak sedang berjalan.";
        if (!paused) return "Game tidak sedang di-pause.";
        paused = false;
        for (UUID u : alive) {
            Player p = Bukkit.getPlayer(u);
            if (p != null && !frozen.contains(u)) removeFreeze(p);
        }
        World w = gameWorld();
        if (w != null && shrinking) {
            double finalSize = cfg().getDouble("border.final-size", 100);
            long remaining = shrinkStart + mins("times.border-duration") * 60L - elapsed;
            if (remaining > 0) w.getWorldBorder().setSize(finalSize, remaining);
            else w.getWorldBorder().setSize(finalSize);
        }
        plugin.broadcast("<green>Game dilanjutkan!");
        return null;
    }

    public String skip(String what) {
        if (phase != Phase.RUNNING) return "Game tidak sedang berjalan.";
        switch (what.toLowerCase()) {
            case "grace" -> elapsed = Math.max(elapsed, mins("times.grace") * 60 - 1);
            case "deathmatch" -> elapsed = Math.max(elapsed, mins("times.deathmatch") * 60 - 1);
            default -> {
                return "Pilih: grace atau deathmatch.";
            }
        }
        plugin.broadcast("<yellow>Admin melompati fase <white>" + what.toLowerCase() + "<yellow>.");
        return null;
    }

    public String shrinkNow() {
        if (phase != Phase.RUNNING) return "Game tidak sedang berjalan.";
        if (shrinking) return "Border sudah menyempit.";
        World w = gameWorld();
        if (w == null) return "World game tidak ditemukan.";
        startShrink(w.getWorldBorder(), cfg().getDouble("border.final-size", 100));
        return null;
    }

    public String revive(Player t) {
        UUID id = t.getUniqueId();
        if (phase != Phase.RUNNING) return "Game tidak sedang berjalan.";
        if (!participants.contains(id)) return t.getName() + " bukan pemain.";
        if (alive.contains(id)) return t.getName() + " masih hidup.";
        Location l = deathLocs.remove(id);
        if (l == null) {
            World w = gameWorld();
            l = w != null ? w.getSpawnLocation() : lobby();
        }
        alive.add(id);
        resetPlayer(t);
        t.teleport(l);
        if (paused) applyFreeze(t);
        plugin.broadcast("<green>" + TBRKUHC.esc(t.getName()) + " <gray>dihidupkan kembali oleh admin.");
        return null;
    }

    public String eliminate(Player t) {
        UUID id = t.getUniqueId();
        if (phase != Phase.RUNNING) return "Game tidak sedang berjalan.";
        if (!alive.contains(id)) return t.getName() + " tidak sedang hidup di game.";
        Location loc = t.getLocation();
        for (ItemStack i : t.getInventory().getContents()) {
            if (i != null && i.getType() != Material.AIR) loc.getWorld().dropItemNaturally(loc, i);
        }
        t.getInventory().clear();
        t.removePotionEffect(PotionEffectType.SLOWNESS);
        t.removePotionEffect(PotionEffectType.JUMP_BOOST);
        frozen.remove(id);
        t.setGameMode(GameMode.SPECTATOR);
        applyNightVisionSpectator(t);
        plugin.broadcast("<red>" + TBRKUHC.esc(t.getName()) + " <gray>dieliminasi oleh admin.");
        handleDeath(t, null, loc);
        return null;
    }

    public String kick(Player t) {
        if (!participants.contains(t.getUniqueId())) return t.getName() + " bukan pemain.";
        removeParticipant(t, true);
        restoreInv(t, true);
        plugin.broadcast("<red>" + TBRKUHC.esc(t.getName()) + " <gray>dikeluarkan dari game oleh admin.");
        return null;
    }

    public String setKills(Player t, int n) {
        if (!participants.contains(t.getUniqueId())) return t.getName() + " bukan pemain.";
        kills.put(t.getUniqueId(), Math.max(0, n));
        return null;
    }

    public String freeze(Player t, boolean on) {
        UUID id = t.getUniqueId();
        if (on) {
            frozen.add(id);
            applyFreeze(t);
        } else {
            frozen.remove(id);
            if (!paused) removeFreeze(t);
        }
        return null;
    }

    public String setRole(Player t, Role r) {
        UUID id = t.getUniqueId();
        if (!participants.contains(id)) return t.getName() + " bukan pemain.";
        plugin.roles().set(id, r);
        if (phase == Phase.RUNNING && alive.contains(id)) plugin.roles().giveKit(t);
        return null;
    }

    public List<String> playerLines() {
        List<String> out = new ArrayList<>();
        for (UUID u : participants) {
            Role r = plugin.roles().get(u);
            Integer tid = isTeamMode() ? teamIdOf(u) : null;
            String state = phase == Phase.LOBBY ? "lobby" : (alive.contains(u) ? "<green>hidup" : "<red>mati");
            out.add((phase == Phase.LOBBY || alive.contains(u) ? "<white>" : "<dark_gray>") + TBRKUHC.esc(name(u))
                    + "<gray> | " + (tid != null ? "T" + tid : "-")
                    + " | " + (r != null ? r.display : "-")
                    + " | " + state + "<gray> | kills <yellow>" + kills(u));
        }
        return out;
    }

    private void applyFreeze(Player p) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, PotionEffect.INFINITE_DURATION, 255, false, false, false));
        p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, PotionEffect.INFINITE_DURATION, 128, false, false, false));
    }

    private void removeFreeze(Player p) {
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.removePotionEffect(PotionEffectType.JUMP_BOOST);
    }

    /** Saat timer deathmatch habis: semua pemain hidup dipindah melingkar di sekeliling titik deathmatch. */
    private void teleportToDeathmatch(World w, double finalSize) {
        double r = cfg().getDouble("deathmatch.radius", 34);
        r = Math.max(10, Math.min(r, finalSize / 2 - 4));
        int protect = cfg().getInt("deathmatch.protect-seconds", 5);

        Map<String, List<Player>> groups = new LinkedHashMap<>();
        for (UUID u : alive) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) groups.computeIfAbsent(unitKey(u), k -> new ArrayList<>()).add(p);
        }
        int n = groups.size();
        if (n == 0) return;
        Location c = deathmatchCenter();

        int i = 0;
        for (List<Player> group : groups.values()) {
            double ang = 2 * Math.PI * i / n;
            i++;
            for (Player p : group) {
                double x = c.getX() + r * Math.cos(ang) + random.nextInt(5) - 2;
                double z = c.getZ() + r * Math.sin(ang) + random.nextInt(5) - 2;
                Location loc = spotNear(w, (int) Math.round(x), (int) Math.round(z));
                loc.setYaw((float) Math.toDegrees(Math.atan2(x - c.getX(), -(z - c.getZ()))));
                loc.setPitch(0f);
                p.teleport(loc);
                if (protect > 0) {
                    p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, protect * 20, 4, false, false, true));
                }
            }
        }
        plugin.broadcast("<dark_red>Semua pemain dipindahkan ke arena deathmatch!");
    }

    private Location spotNear(World w, int x, int z) {
        int[][] offs = {{0, 0}, {2, 0}, {-2, 0}, {0, 2}, {0, -2}, {3, 3}, {-3, -3}, {3, -3}, {-3, 3},
                {5, 0}, {-5, 0}, {0, 5}, {0, -5}};
        for (int[] o : offs) {
            Location l = surface(w, x + o[0], z + o[1]);
            if (l != null) return l;
        }
        return w.getHighestBlockAt(x, z).getLocation().add(0.5, 1, 0.5);
    }

    /** Pemain yang jadi spectator saat game berlangsung tidak boleh pindah ke survival. */
    public boolean isSpectatorLocked(UUID id) {
        if (phase == Phase.LOBBY) return false;
        return spectators.contains(id) || (participants.contains(id) && !alive.contains(id));
    }

    /** Kembalikan barang asli, set survival, lalu pindahkan ke lobby. */
    private void returnToLobby(Player p) {
        if (!(cfg().getBoolean("restore-inventory", true) && plugin.inventories().restore(p, false))) {
            resetPlayer(p);
        }
        p.setGameMode(GameMode.SURVIVAL);
        p.teleport(lobby());
    }

    // ---------- arena, spawn, night vision, perayaan ----------

    public Location arenaCenter() {
        World w = gameWorld();
        if (w == null) return lobby();
        ConfigurationSection s = cfg().getConfigurationSection("arena.center");
        if (s != null) return new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"));
        return new Location(w, 0, w.getHighestBlockYAt(0, 0) + 1, 0);
    }

    public Location deathmatchCenter() {
        World w = gameWorld();
        ConfigurationSection s = cfg().getConfigurationSection("deathmatch.center");
        if (w != null && s != null) return new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"));
        return arenaCenter();
    }

    public Location spectatorSpawn() {
        if (gameWorld() == null) return lobby();
        return arenaCenter().add(0, 15, 0);
    }

    public void setArenaCenter(Location l) {
        cfg().set("arena.center.x", l.getX());
        cfg().set("arena.center.y", l.getY());
        cfg().set("arena.center.z", l.getZ());
        plugin.saveConfig();
    }

    /** null = hapus, kembali ke pusat arena. */
    public void setDeathmatchCenter(Location l) {
        if (l == null) {
            cfg().set("deathmatch.center", null);
        } else {
            cfg().set("deathmatch.center.x", l.getX());
            cfg().set("deathmatch.center.y", l.getY());
            cfg().set("deathmatch.center.z", l.getZ());
        }
        plugin.saveConfig();
    }

    public List<Location> fixedSpawns(World w) {
        List<Location> out = new ArrayList<>();
        for (String s : cfg().getStringList("arena.spawns")) {
            String[] p = s.split(",");
            if (p.length < 3) continue;
            try {
                float yaw = p.length > 3 ? Float.parseFloat(p[3].trim()) : 0f;
                out.add(new Location(w, Double.parseDouble(p[0].trim()), Double.parseDouble(p[1].trim()),
                        Double.parseDouble(p[2].trim()), yaw, 0f));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public int addSpawn(Location l) {
        List<String> list = new ArrayList<>(cfg().getStringList("arena.spawns"));
        list.add(String.format(Locale.ROOT, "%.1f,%.1f,%.1f,%.0f", l.getX(), l.getY(), l.getZ(), l.getYaw()));
        cfg().set("arena.spawns", list);
        plugin.saveConfig();
        return list.size();
    }

    public void clearSpawns() {
        cfg().set("arena.spawns", new ArrayList<String>());
        plugin.saveConfig();
    }

    public List<String> spawnStrings() {
        return cfg().getStringList("arena.spawns");
    }

    public void applyNightVision(Player p) {
        if (!cfg().getBoolean("night-vision.enabled", true)) return;
        boolean icon = cfg().getBoolean("night-vision.show-icon", false);
        p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, PotionEffect.INFINITE_DURATION, 0,
                false, false, icon));
    }

    public void applyNightVisionSpectator(Player p) {
        if (cfg().getBoolean("night-vision.spectators", true)) applyNightVision(p);
    }

    public void removeNightVision(Player p) {
        p.removePotionEffect(PotionEffectType.NIGHT_VISION);
    }

    /** Kembang api dan cincin partikel di sekeliling pemenang selama jeda akhir game. */
    private void startCelebration(long totalTicks) {
        if (!cfg().getBoolean("celebration.enabled", true)) return;
        List<Player> winners = new ArrayList<>();
        for (UUID u : alive) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) winners.add(p);
        }
        if (winners.isEmpty()) return;
        boolean fireworks = cfg().getBoolean("celebration.fireworks", true);
        boolean particles = cfg().getBoolean("celebration.particles", true);

        celebrationTask = new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t += 5;
                if (t > totalTicks) {
                    cancel();
                    return;
                }
                for (Player p : winners) {
                    if (!p.isOnline()) continue;
                    Location base = p.getLocation();
                    if (particles) {
                        for (int i = 0; i < 12; i++) {
                            double a = t * 0.06 + i * (2 * Math.PI / 12);
                            base.getWorld().spawnParticle(Particle.END_ROD,
                                    base.getX() + Math.cos(a) * 2, base.getY() + 1, base.getZ() + Math.sin(a) * 2,
                                    1, 0, 0, 0, 0);
                        }
                    }
                    if (fireworks && t % 20 == 0) shootFirework(base);
                }
            }
        }.runTaskTimer(plugin, 0L, 5L);
    }

    private void shootFirework(Location base) {
        Location l = base.clone().add(random.nextInt(7) - 3, 1, random.nextInt(7) - 3);
        Firework f = (Firework) l.getWorld().spawnEntity(l, EntityType.FIREWORK_ROCKET);
        FireworkMeta m = f.getFireworkMeta();
        m.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE)
                .withColor(Color.RED, Color.WHITE).withFade(Color.WHITE).flicker(true).trail(true).build());
        m.setPower(0);
        f.setFireworkMeta(m);
        f.detonate();
    }

    // ---------- helpers ----------

    public void resetPlayer(Player p) {
        p.setGameMode(GameMode.SURVIVAL);
        p.getInventory().clear();
        p.getInventory().setArmorContents(new ItemStack[4]);
        p.getInventory().setItemInOffHand(null);
        for (PotionEffect e : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(e.getType());
        p.setAbsorptionAmount(0);
        p.setHealth(20.0);
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setExp(0);
        p.setLevel(0);
        p.setFireTicks(0);
        p.setFallDistance(0);
    }

    private Location surface(World w, int x, int z) {
        Block top = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        Material m = top.getType();
        if (top.isLiquid() || !m.isSolid() || UNSAFE.contains(m)
                || Tag.LOGS.isTagged(m) || Tag.LEAVES.isTagged(m)) return null;
        return top.getLocation().add(0.5, 1, 0.5);
    }

    private Location findSpot(World w, List<Location> used) {
        int r = Math.max(10, (int) (w.getWorldBorder().getSize() / 2) - 25);
        double minDist = cfg().getDouble("scatter.min-distance", 100);
        Location best = null;
        Location ac = arenaCenter();
        Location dc = deathmatchCenter();
        for (int i = 0; i < 80; i++) {
            int x = ac.getBlockX() + random.nextInt(r * 2 + 1) - r;
            int z = ac.getBlockZ() + random.nextInt(r * 2 + 1) - r;
            Location loc = surface(w, x, z);
            if (loc == null) continue;
            double ddx = loc.getX() - dc.getX(), ddz = loc.getZ() - dc.getZ();
            if (ddx * ddx + ddz * ddz < 40 * 40) continue;
            best = loc;
            double need = i < 50 ? minDist : minDist / 4;
            boolean ok = true;
            for (Location u : used) {
                double dx = u.getX() - loc.getX(), dz = u.getZ() - loc.getZ();
                if (dx * dx + dz * dz < need * need) {
                    ok = false;
                    break;
                }
            }
            if (ok) return loc;
        }
        return best != null ? best : w.getSpawnLocation();
    }

    private Location nearby(World w, Location base) {
        for (int i = 0; i < 10; i++) {
            Location l = surface(w, base.getBlockX() + random.nextInt(7) - 3, base.getBlockZ() + random.nextInt(7) - 3);
            if (l != null) return l;
        }
        return base.clone();
    }
}
