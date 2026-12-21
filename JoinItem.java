package me.tbrk.uhc;

import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.UUID;

/** Item "Join UHC" di hotbar untuk pemain yang belum ikut. Klik kanan = /uhc join. */
public final class JoinItem implements Listener {

    private final TBRKUHC plugin;
    private final NamespacedKey key;

    public JoinItem(TBRKUHC plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "join_item");
    }

    private Material material() {
        Material m = Material.matchMaterial(plugin.getConfig().getString("join-item.material", "EMERALD"));
        return m == null ? Material.EMERALD : m;
    }

    private ItemStack create() {
        ItemStack it = new ItemStack(material());
        ItemMeta m = it.getItemMeta();
        m.displayName(TBRKUHC.mm(plugin.getConfig().getString("join-item.name", "&a&lJoin UHC"))
                .decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(TBRKUHC.mm("<gray>Klik kanan untuk ikut UHC").decoration(TextDecoration.ITALIC, false)));
        m.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    public boolean isJoinItem(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    public boolean has(Player p) {
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            if (isJoinItem(p.getInventory().getItem(i))) return true;
        }
        return false;
    }

    public void remove(Player p) {
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            if (isJoinItem(p.getInventory().getItem(i))) p.getInventory().setItem(i, null);
        }
    }

    /** Beri atau hapus item sesuai kondisi pemain dan game. */
    public void refresh(Player p) {
        Game g = plugin.game();
        UUID id = p.getUniqueId();
        boolean want = plugin.getConfig().getBoolean("join-item.enabled", true)
                && g.isEnabled()
                && g.getPhase() == Game.Phase.LOBBY
                && !g.isParticipant(id)
                && !g.isAdmin(id);

        if (!want) {
            remove(p);
            return;
        }
        if (has(p)) return;

        // slot hotbar kosong pertama, supaya barang pemain tidak tertimpa
        for (int i = 0; i < 9; i++) {
            ItemStack cur = p.getInventory().getItem(i);
            if (cur == null || cur.getType() == Material.AIR) {
                p.getInventory().setItem(i, create());
                return;
            }
        }
        p.sendMessage(plugin.prefixed("<yellow>Hotbar penuh. Ketik <white>/uhc join<yellow> untuk ikut UHC."));
    }

    public void refreshAll() {
        for (Player p : Bukkit.getOnlinePlayers()) refresh(p);
    }

    // ---------- events ----------

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!isJoinItem(e.getItem())) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;

        Player p = e.getPlayer();
        Game g = plugin.game();
        String r = g.join(p);
        if (r != null) {
            plugin.err(p, r);
            if (!g.isEnabled() || g.getPhase() != Game.Phase.LOBBY) remove(p);
            return;
        }
        plugin.broadcast("<green>" + TBRKUHC.esc(p.getName()) + " <gray>bergabung. ("
                + g.participants().size() + " pemain)");
        p.sendMessage(plugin.prefixed("<yellow>Pilih role lewat item <white>Nether Star<yellow> di hotbar."));
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (isJoinItem(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        boolean moving = isJoinItem(e.getCurrentItem()) || isJoinItem(e.getCursor());
        if (!moving && e.getClick() == ClickType.NUMBER_KEY) {
            moving = isJoinItem(p.getInventory().getItem(e.getHotbarButton()));
        }
        if (moving) e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(this::isJoinItem);
    }
}
