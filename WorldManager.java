package me.tbrk.uhc;

import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;

/**
 * Map custom: folder di plugins/TBRKUHC/maps/<map> disalin menjadi world game,
 * dan disalin ulang setiap game selesai supaya world dan loot kembali seperti semula.
 */
public final class WorldManager {

    private final TBRKUHC plugin;
    private volatile boolean ready = true;

    public WorldManager(TBRKUHC plugin) {
        this.plugin = plugin;
    }

    public boolean isReady() {
        return ready;
    }

    public boolean enabled() {
        return plugin.getConfig().getBoolean("world-reset.enabled", false)
                && !plugin.getConfig().getString("world-reset.map", "").isBlank();
    }

    /** Dipanggil saat plugin menyala: siapkan world game dari map. */
    public void init() {
        if (!enabled()) return;
        ready = false;
        Bukkit.getScheduler().runTask(plugin, this::rebuild);
    }

    public void applySettings(World w) {
        String diff = plugin.getConfig().getString("world-settings.difficulty", "normal");
        try {
            w.setDifficulty(Difficulty.valueOf(diff.toUpperCase()));
        } catch (IllegalArgumentException ignored) {
        }
    }

    /** Hapus world game lalu salin ulang dari map, kemudian muat kembali. */
    public void rebuild() {
        if (!enabled()) {
            ready = true;
            return;
        }
        String name = plugin.getConfig().getString("world", "world");
        File mapDir = new File(plugin.getDataFolder(), "maps/" + plugin.getConfig().getString("world-reset.map"));
        if (!mapDir.isDirectory()) {
            plugin.getLogger().warning("Folder map tidak ditemukan: " + mapDir.getPath() + " (reset world dilewati)");
            ready = true;
            return;
        }
        World main = Bukkit.getWorlds().get(0);
        if (main.getName().equals(name)) {
            plugin.getLogger().warning("World game tidak boleh sama dengan world utama server. Reset dilewati.");
            ready = true;
            return;
        }

        ready = false;
        World w = Bukkit.getWorld(name);
        if (w != null) {
            Location out = plugin.game().lobby();
            if (out.getWorld() == null || out.getWorld().equals(w)) out = main.getSpawnLocation();
            for (Player p : new ArrayList<>(w.getPlayers())) p.teleport(out);
            if (!Bukkit.unloadWorld(w, false)) {
                plugin.getLogger().warning("Gagal melepas world '" + name + "'. Reset dibatalkan.");
                ready = true;
                return;
            }
        }

        File target = new File(Bukkit.getWorldContainer(), name);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = true;
            try {
                deleteDir(target.toPath());
                copyDir(mapDir.toPath(), target.toPath());
                Files.deleteIfExists(new File(target, "uid.dat").toPath());
                Files.deleteIfExists(new File(target, "session.lock").toPath());
            } catch (IOException e) {
                ok = false;
                plugin.getLogger().warning("Gagal menyalin map: " + e.getMessage());
            }
            boolean copied = ok;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (copied) {
                    World nw = new WorldCreator(name).createWorld();
                    if (nw == null) plugin.getLogger().warning("Gagal memuat world '" + name + "'.");
                    else applySettings(nw);
                }
                ready = true;
                plugin.getLogger().info("Arena siap.");
            });
        });
    }

    private static void deleteDir(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void copyDir(Path from, Path to) throws IOException {
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(to.resolve(from.relativize(d).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.copy(file, to.resolve(from.relativize(file).toString()), StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
