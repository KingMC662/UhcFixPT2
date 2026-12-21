package me.tbrk.uhc;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Menyimpan barang pemain ke file saat /uhc join, dan mengembalikannya nanti. */
public final class InventoryStore {

    private final TBRKUHC plugin;
    private final File dir;

    public InventoryStore(TBRKUHC plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "inventories");
        this.dir.mkdirs();
    }

    private File file(UUID id) {
        return new File(dir, id + ".yml");
    }

    public boolean has(UUID id) {
        return file(id).exists();
    }

    /** Simpan kondisi pemain. Kalau sudah ada simpanan lama, tidak ditimpa. */
    public void save(Player p) {
        UUID id = p.getUniqueId();
        if (has(id)) return;

        YamlConfiguration y = new YamlConfiguration();
        y.set("contents", p.getInventory().getContents());
        y.set("level", p.getLevel());
        y.set("exp", (double) p.getExp());
        y.set("health", p.getHealth());
        y.set("food", p.getFoodLevel());
        y.set("saturation", (double) p.getSaturation());
        y.set("gamemode", p.getGameMode().name());
        y.set("location", p.getLocation());
        y.set("effects", new ArrayList<>(p.getActivePotionEffects()));
        try {
            y.save(file(id));
        } catch (IOException e) {
            plugin.getLogger().warning("Gagal menyimpan inventory " + p.getName() + ": " + e.getMessage());
        }
    }

    /** Kembalikan kondisi pemain. Return true kalau ada simpanan. */
    public boolean restore(Player p, boolean teleport) {
        File f = file(p.getUniqueId());
        if (!f.exists()) return false;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);

        for (PotionEffect e : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(e.getType());

        ItemStack[] contents = new ItemStack[p.getInventory().getSize()];
        List<?> raw = y.getList("contents");
        if (raw != null) {
            for (int i = 0; i < raw.size() && i < contents.length; i++) {
                Object o = raw.get(i);
                contents[i] = o instanceof ItemStack s ? s : null;
            }
        }
        p.getInventory().setContents(contents);

        p.setLevel(y.getInt("level", 0));
        p.setExp((float) y.getDouble("exp", 0));
        p.setAbsorptionAmount(0);
        p.setHealth(Math.max(1.0, Math.min(20.0, y.getDouble("health", 20.0))));
        p.setFoodLevel(y.getInt("food", 20));
        p.setSaturation((float) y.getDouble("saturation", 5.0));
        p.setFireTicks(0);

        try {
            p.setGameMode(GameMode.valueOf(y.getString("gamemode", "SURVIVAL")));
        } catch (IllegalArgumentException ex) {
            p.setGameMode(GameMode.SURVIVAL);
        }

        List<?> eff = y.getList("effects");
        if (eff != null) {
            for (Object o : eff) {
                if (o instanceof PotionEffect pe) p.addPotionEffect(pe);
            }
        }

        Location loc = y.getLocation("location");
        f.delete();
        if (teleport && loc != null && loc.getWorld() != null) p.teleport(loc);
        return true;
    }
}
