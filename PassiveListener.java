package me.tbrk.uhc;

import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Random;

/** Kemampuan pasif tiap role. Hanya aktif saat game berjalan dan pemain masih hidup. */
public final class PassiveListener implements Listener {

    private final TBRKUHC plugin;
    private final Game game;
    private final Random random = new Random();

    public PassiveListener(TBRKUHC plugin) {
        this.plugin = plugin;
        this.game = plugin.game();
    }

    private boolean isRole(Player p, Role r) {
        return game.isRunning() && game.isAlive(p.getUniqueId()) && plugin.roles().get(p.getUniqueId()) == r;
    }

    private double cfg(String path, double def) {
        return plugin.getConfig().getDouble(path, def);
    }

    private boolean roll(double chance) {
        return chance > 0 && random.nextDouble() < chance;
    }

    private void fx(Player p, String text) {
        p.sendActionBar(TBRKUHC.mm("<aqua>" + text));
        plugin.sound(p, "passive", "entity.experience_orb.pickup", 1.2f);
    }

    // ---------- Miner: peluang ore double ----------

    @EventHandler(ignoreCancelled = true)
    public void onOreDrop(BlockDropItemEvent e) {
        Player p = e.getPlayer();
        if (!isRole(p, Role.MINER)) return;
        if (!e.getBlockState().getType().name().endsWith("_ORE")) return;
        if (p.getInventory().getItemInMainHand().containsEnchantment(Enchantment.SILK_TOUCH)) return;
        if (!roll(cfg("roles.miner.double-ore-chance", 0.30))) return;

        for (Item it : e.getItems()) {
            ItemStack s = it.getItemStack();
            s.setAmount(s.getAmount() * 2);
            it.setItemStack(s);
        }
        fx(p, "Ore double!");
    }

    // ---------- Enchanter dan Alchemist: lemparan tidak mengurangi item ----------

    @EventHandler(ignoreCancelled = true)
    public void onLaunch(PlayerLaunchProjectileEvent e) {
        Player p = e.getPlayer();
        Material m = e.getItemStack().getType();

        if (m == Material.EXPERIENCE_BOTTLE && isRole(p, Role.ENCHANTER)) {
            if (roll(cfg("roles.enchanter.save-xp-bottle-chance", 0.30))) {
                e.setShouldConsume(false);
                fx(p, "Botol tidak terpakai!");
            }
        } else if (m == Material.SPLASH_POTION && isRole(p, Role.ALCHEMIST)) {
            if (roll(cfg("roles.alchemist.return-splash-chance", 0.30))) {
                e.setShouldConsume(false);
                fx(p, "Potion kembali!");
            }
        }
    }

    // ---------- Trapper: barang kit kembali ----------

    private boolean inTrapperKit(Material m) {
        for (ItemStack k : plugin.roles().kit(Role.TRAPPER)) {
            if (k.getType() == m) return true;
        }
        return false;
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        if (!isRole(p, Role.TRAPPER) || p.getGameMode() == GameMode.CREATIVE) return;
        Material m = e.getItemInHand().getType();
        if (!inTrapperKit(m)) return;
        if (!roll(cfg("roles.trapper.return-kit-chance", 0.30))) return;

        Bukkit.getScheduler().runTask(plugin, () -> p.getInventory().addItem(new ItemStack(m)));
        fx(p, "Barang kembali!");
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        Player p = e.getPlayer();
        if (!isRole(p, Role.TRAPPER) || p.getGameMode() == GameMode.CREATIVE) return;
        Material bucket = e.getBucket();
        if (!inTrapperKit(bucket)) return;
        if (!roll(cfg("roles.trapper.return-kit-chance", 0.30))) return;

        e.setItemStack(new ItemStack(bucket));
        fx(p, "Barang kembali!");
    }

    @EventHandler(ignoreCancelled = true)
    public void onItemDamage(PlayerItemDamageEvent e) {
        Player p = e.getPlayer();
        if (e.getItem().getType() != Material.FLINT_AND_STEEL) return;
        if (!isRole(p, Role.TRAPPER) || !inTrapperKit(Material.FLINT_AND_STEEL)) return;
        if (!roll(cfg("roles.trapper.return-kit-chance", 0.30))) return;

        e.setCancelled(true);
        fx(p, "Barang kembali!");
    }

    // ---------- Warrior: Strength setelah kill ----------

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || killer.equals(victim)) return;
        if (!game.isParticipant(victim.getUniqueId())) return;
        if (!isRole(killer, Role.WARRIOR)) return;

        int seconds = (int) cfg("roles.warrior.kill-strength-seconds", 60);
        int level = Math.max(1, (int) cfg("roles.warrior.kill-strength-level", 1));
        killer.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, seconds * 20, level - 1));
        fx(killer, "Strength aktif!");
    }

    // ---------- Bowwer: bonus damage tembakan jauh ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArrow(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        if (!(e.getDamager() instanceof AbstractArrow arrow) || !(arrow.getShooter() instanceof Player shooter)) return;
        if (!isRole(shooter, Role.BOWWER) || !game.isParticipant(victim.getUniqueId())) return;
        if (!shooter.getWorld().equals(victim.getWorld())) return;

        double bonus = cfg("roles.bowwer.long-shot-bonus", 0.30);
        double minDist = cfg("roles.bowwer.long-shot-distance", 15);
        if (bonus <= 0 || shooter.getLocation().distance(victim.getLocation()) < minDist) return;

        e.setDamage(e.getDamage() * (1 + bonus));
        fx(shooter, "Tembakan jauh!");
    }
}
