package me.tbrk.uhc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;

public final class RoleManager implements Listener {

    private static final int SELECTOR_SLOT = 4;
    private static final int KIT_BACK_SLOT = 36;
    private static final int KIT_SELECT_SLOT = 40;

    public static final class RoleGui implements InventoryHolder {
        private Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    public static final class KitGui implements InventoryHolder {
        private Inventory inv;
        private final Role role;

        KitGui(Role role) {
            this.role = role;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final TBRKUHC plugin;
    private final NamespacedKey selectorKey;
    private final Map<UUID, Role> chosen = new HashMap<>();

    public RoleManager(TBRKUHC plugin) {
        this.plugin = plugin;
        this.selectorKey = new NamespacedKey(plugin, "role_selector");
    }

    // ---------- state ----------

    public Role get(UUID id) { return chosen.get(id); }
    public void set(UUID id, Role r) { chosen.put(id, r); }
    public void remove(UUID id) { chosen.remove(id); }
    public void clear() { chosen.clear(); }

    // ---------- kit ----------

    /** Format baris kit: MATERIAL:jumlah  atau  MATERIAL:jumlah:enchant=level,enchant=level */
    public List<ItemStack> kit(Role r) {
        List<ItemStack> out = new ArrayList<>();
        for (String s : plugin.getConfig().getStringList("roles." + r.key() + ".kit")) {
            String[] parts = s.split(":", 3);
            Material m = Material.matchMaterial(parts[0].trim());
            if (m == null) continue;
            int amount = 1;
            if (parts.length > 1) {
                try {
                    amount = Math.max(1, Integer.parseInt(parts[1].trim()));
                } catch (NumberFormatException ignored) {
                }
            }
            ItemStack item = new ItemStack(m, amount);
            if (parts.length > 2) applyEnchants(item, parts[2]);
            out.add(item);
        }
        return out;
    }

    private void applyEnchants(ItemStack item, String spec) {
        for (String e : spec.split(",")) {
            String[] kv = e.split("=");
            if (kv.length != 2) continue;
            Enchantment ench = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(kv[0].trim().toLowerCase()));
            if (ench == null) continue;
            int level;
            try {
                level = Math.max(1, Integer.parseInt(kv[1].trim()));
            } catch (NumberFormatException ex) {
                continue;
            }
            item.addUnsafeEnchantment(ench, level);
        }
    }

    /** Beri kit sesuai role yang dipilih pemain. Kalau belum memilih, tidak dapat kit. */
    public void giveKit(Player p) {
        Role r = chosen.get(p.getUniqueId());
        if (r == null) {
            p.sendMessage(plugin.prefixed("<yellow>Kamu tidak memilih role, jadi tidak mendapat kit."));
            return;
        }
        for (ItemStack it : kit(r)) {
            p.getInventory().addItem(it).values()
                    .forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
        }
        p.sendMessage(plugin.prefixed("<green>Role <white>" + r.display + "<green>: kit diterima."));
    }

    // ---------- item pemilih role ----------

    public ItemStack selector() {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        ItemMeta m = item.getItemMeta();
        m.displayName(plain("<yellow><bold>Pilih Role"));
        m.lore(List.of(plain("<gray>Klik kanan untuk memilih role")));
        m.getPersistentDataContainer().set(selectorKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(m);
        return item;
    }

    public boolean isSelector(ItemStack item) {
        if (item == null || item.getType() != Material.NETHER_STAR || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(selectorKey, PersistentDataType.BYTE);
    }

    public void giveSelector(Player p) {
        p.getInventory().setItem(SELECTOR_SLOT, selector());
    }

    public void removeSelector(Player p) {
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            if (isSelector(p.getInventory().getItem(i))) p.getInventory().setItem(i, null);
        }
    }

    // ---------- teks perk ----------

    private static String pct(double d) {
        return String.valueOf(Math.round(d * 100));
    }

    private static String timeText(int seconds) {
        return seconds % 60 == 0 ? (seconds / 60) + " menit" : seconds + " detik";
    }

    private String perk(Role r) {
        FileConfiguration c = plugin.getConfig();
        String base = "roles." + r.key() + ".";
        String s = c.getString(base + "perk", "");
        switch (r) {
            case ENCHANTER -> s = s.replace("{chance}", pct(c.getDouble(base + "save-xp-bottle-chance", 0.30)));
            case MINER -> s = s.replace("{chance}", pct(c.getDouble(base + "double-ore-chance", 0.30)));
            case TRAPPER -> s = s.replace("{chance}", pct(c.getDouble(base + "return-kit-chance", 0.30)));
            case BOWWER -> s = s.replace("{distance}", String.valueOf(c.getInt(base + "long-shot-distance", 15)))
                    .replace("{bonus}", pct(c.getDouble(base + "long-shot-bonus", 0.30)));
            case ALCHEMIST -> s = s.replace("{chance}", pct(c.getDouble(base + "return-splash-chance", 0.30)));
            case WARRIOR -> s = s.replace("{time}", timeText(c.getInt(base + "kill-strength-seconds", 60)))
                    .replace("{level}", String.valueOf(c.getInt(base + "kill-strength-level", 1)));
        }
        return s;
    }

    // ---------- GUI menu role ----------

    public void openGui(Player p) {
        RoleGui holder = new RoleGui();
        Inventory inv = Bukkit.createInventory(holder, 27, TBRKUHC.mm("<red><bold>Pilih Role"));
        holder.inv = inv;
        fill(inv, p);
        p.openInventory(inv);
    }

    private void fill(Inventory inv, Player p) {
        Role current = chosen.get(p.getUniqueId());
        ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta pm = pane.getItemMeta();
        pm.displayName(Component.text(" "));
        pane.setItemMeta(pm);
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, pane);
        for (Role r : Role.values()) inv.setItem(r.slot, roleIcon(r, r == current));
    }

    private ItemStack roleIcon(Role r, boolean selected) {
        FileConfiguration c = plugin.getConfig();
        ItemStack it = new ItemStack(r.icon);
        ItemMeta m = it.getItemMeta();
        m.displayName(plain("<yellow><bold>" + r.display));

        List<Component> lore = new ArrayList<>();
        String desc = c.getString("roles." + r.key() + ".description", "");
        if (!desc.isBlank()) lore.add(plain("<gray>" + desc));
        lore.add(Component.empty());
        lore.add(plain("<yellow>Perk:"));
        lore.add(plain("<white>" + perk(r)));
        lore.add(Component.empty());
        if (selected) lore.add(plain("<green>✔ Dipilih"));
        lore.add(plain("<green>Klik kiri untuk memilih"));
        lore.add(plain("<aqua>Klik kanan untuk melihat isi kit"));
        m.lore(lore);
        m.setEnchantmentGlintOverride(selected);
        m.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        it.setItemMeta(m);
        return it;
    }

    // ---------- GUI isi kit ----------

    public void openKit(Player p, Role r) {
        KitGui holder = new KitGui(r);
        Inventory inv = Bukkit.createInventory(holder, 45, TBRKUHC.mm("<red><bold>" + r.display + " Kit"));
        holder.inv = inv;

        inv.setItem(4, roleIcon(r, chosen.get(p.getUniqueId()) == r));
        int slot = 9;
        for (ItemStack k : kit(r)) {
            if (slot > 35) break;
            inv.setItem(slot++, k.clone());
        }
        inv.setItem(KIT_BACK_SLOT, button(Material.ARROW, "<yellow><bold>Kembali", "<gray>Kembali ke menu role"));
        if (canSelect(p)) {
            inv.setItem(KIT_SELECT_SLOT, button(Material.EMERALD, "<green><bold>Pilih Role Ini",
                    "<gray>Klik untuk memilih " + r.display));
        }
        p.openInventory(inv);
    }

    private ItemStack button(Material m, String name, String lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(plain(name));
        meta.lore(List.of(plain(lore)));
        it.setItemMeta(meta);
        return it;
    }

    private boolean canSelect(Player p) {
        Game g = plugin.game();
        return g.getPhase() == Game.Phase.LOBBY && g.isParticipant(p.getUniqueId());
    }

    private void select(Player p, Role r) {
        chosen.put(p.getUniqueId(), r);
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 1f, 1.2f);
        p.sendMessage(plugin.prefixed("<green>Role dipilih: <white>" + r.display));
    }

    private static Component plain(String mini) {
        return TBRKUHC.mm(mini).decoration(TextDecoration.ITALIC, false);
    }

    // ---------- events ----------

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        InventoryHolder holder = e.getInventory().getHolder();

        if (holder instanceof RoleGui gui) {
            e.setCancelled(true);
            if (e.getClickedInventory() == null || e.getClickedInventory() != e.getView().getTopInventory()) return;
            Role r = Role.bySlot(e.getSlot());
            if (r == null) return;

            if (e.getClick().isRightClick()) {
                Bukkit.getScheduler().runTask(plugin, () -> openKit(p, r));
                return;
            }
            if (!canSelect(p)) {
                p.closeInventory();
                plugin.err(p, "Role hanya bisa dipilih di lobby setelah /uhc join.");
                return;
            }
            select(p, r);
            fill(gui.inv, p);
            return;
        }

        if (holder instanceof KitGui kit) {
            e.setCancelled(true);
            if (e.getClickedInventory() == null || e.getClickedInventory() != e.getView().getTopInventory()) return;
            if (e.getSlot() == KIT_BACK_SLOT) {
                Bukkit.getScheduler().runTask(plugin, () -> openGui(p));
            } else if (e.getSlot() == KIT_SELECT_SLOT && canSelect(p)) {
                select(p, kit.role);
                p.closeInventory();
            }
            return;
        }

        // item pemilih role tidak boleh dipindah di lobby
        if (plugin.game().getPhase() == Game.Phase.LOBBY && plugin.game().isParticipant(p.getUniqueId())) {
            boolean moving = isSelector(e.getCurrentItem()) || isSelector(e.getCursor());
            if (!moving && e.getClick() == ClickType.NUMBER_KEY) {
                moving = isSelector(p.getInventory().getItem(e.getHotbarButton()));
            }
            if (moving) e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getInventory().getHolder();
        if (h instanceof RoleGui || h instanceof KitGui) e.setCancelled(true);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (isSelector(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!isSelector(e.getItem())) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;

        Player p = e.getPlayer();
        if (!canSelect(p)) {
            removeSelector(p);
            return;
        }
        openGui(p);
    }
}
