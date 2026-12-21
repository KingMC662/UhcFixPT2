package me.tbrk.uhc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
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
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

/**
 * Item hotbar "Buat Tim" / "Tim Saya" dan GUI-nya (anggota tim, undang pemain).
 * Hanya aktif di mode team.
 */
public final class TeamUi implements Listener {

    public static final int SLOT = 5;
    private static final int[] MEMBER_SLOTS = {10, 11, 12, 13, 14, 15, 16};

    public static final class TeamGui implements InventoryHolder {
        private Inventory inv;
        private final Map<Integer, UUID> members = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    public static final class InviteGui implements InventoryHolder {
        private Inventory inv;
        private final Map<Integer, UUID> targets = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final TBRKUHC plugin;
    private final NamespacedKey key;
    private BukkitTask task;

    public TeamUi(TBRKUHC plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "team_item");
    }

    public void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof TeamGui tg) fillTeam(tg, p);
        }
    }

    private static Component plain(String mini) {
        return TBRKUHC.mm(mini).decoration(TextDecoration.ITALIC, false);
    }

    // ---------- item ----------

    private ItemStack createItem() {
        ItemStack it = new ItemStack(Material.WHITE_BANNER);
        ItemMeta m = it.getItemMeta();
        m.displayName(plain("<green><bold>Buat Tim"));
        m.lore(List.of(plain("<gray>Klik kanan untuk membuat tim")));
        m.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    private ItemStack teamItem(Player p) {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta m = (SkullMeta) it.getItemMeta();
        m.setOwningPlayer(p);
        m.displayName(plain("<aqua><bold>Tim Saya"));
        m.lore(List.of(plain("<gray>Klik kanan untuk melihat anggota tim")));
        m.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 2);
        it.setItemMeta(m);
        return it;
    }

    public boolean isTeamItem(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        Material t = item.getType();
        if (t != Material.WHITE_BANNER && t != Material.PLAYER_HEAD) return false;
        return item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    public void removeItems(Player p) {
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            if (isTeamItem(p.getInventory().getItem(i))) p.getInventory().setItem(i, null);
        }
    }

    /** Sesuaikan item hotbar pemain dengan status tim-nya. */
    public void refresh(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p == null) return;
        Game g = plugin.game();
        if (!g.isEnabled() || !g.isTeamMode() || !g.isParticipant(id)) {
            removeItems(p);
            return;
        }
        TeamManager.UTeam t = plugin.teams().get(id);
        ItemStack want = null;
        if (g.getPhase() == Game.Phase.LOBBY) want = t == null ? createItem() : teamItem(p);
        else if (t != null) want = teamItem(p);

        if (want == null) {
            removeItems(p);
            return;
        }
        ItemStack cur = p.getInventory().getItem(SLOT);
        if (cur == null || cur.getType() == Material.AIR || isTeamItem(cur)) {
            p.getInventory().setItem(SLOT, want);
        }
    }

    public void refreshAll() {
        for (UUID u : new ArrayList<>(plugin.game().participants())) refresh(u);
    }

    // ---------- GUI ----------

    private ItemStack button(Material m, String name, String lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(plain(name));
        meta.lore(List.of(plain(lore)));
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack pane() {
        ItemStack it = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text(" "));
        it.setItemMeta(m);
        return it;
    }

    public void openTeam(Player p) {
        TeamManager.UTeam t = plugin.teams().get(p.getUniqueId());
        if (t == null) return;
        TeamGui holder = new TeamGui();
        Inventory inv = Bukkit.createInventory(holder, 27, TBRKUHC.mm("<aqua><bold>Tim #" + t.id));
        holder.inv = inv;
        fillTeam(holder, p);
        p.openInventory(inv);
    }

    private void fillTeam(TeamGui holder, Player viewer) {
        TeamManager.UTeam t = plugin.teams().get(viewer.getUniqueId());
        if (t == null) {
            viewer.closeInventory();
            return;
        }
        Game g = plugin.game();
        Inventory inv = holder.inv;
        inv.clear();
        holder.members.clear();
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, pane());

        boolean lobby = g.getPhase() == Game.Phase.LOBBY;
        boolean viewerLeader = t.leader.equals(viewer.getUniqueId());

        int idx = 0;
        for (UUID u : t.members) {
            if (idx >= MEMBER_SLOTS.length) break;
            boolean kickable = viewerLeader && lobby && !u.equals(viewer.getUniqueId());
            inv.setItem(MEMBER_SLOTS[idx], memberHead(u, t, viewer, kickable));
            holder.members.put(MEMBER_SLOTS[idx], u);
            idx++;
        }
        if (lobby) {
            inv.setItem(22, button(Material.PAPER, "<green><bold>Undang Pemain", "<gray>Klik untuk memilih pemain"));
            inv.setItem(18, button(Material.BARRIER, "<red><bold>Keluar dari Tim", "<gray>Klik untuk keluar"));
            if (viewerLeader) {
                inv.setItem(26, button(Material.TNT, "<dark_red><bold>Bubarkan Tim",
                        "<gray>Hapus tim ini untuk semua anggota"));
            }
        }
    }

    private ItemStack memberHead(UUID u, TeamManager.UTeam t, Player viewer, boolean kickable) {
        Game g = plugin.game();
        OfflinePlayer op = Bukkit.getOfflinePlayer(u);
        Player online = Bukkit.getPlayer(u);
        boolean leader = t.leader.equals(u);
        String name = online != null ? online.getName() : (op.getName() != null ? op.getName() : g.name(u));

        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta m = (SkullMeta) it.getItemMeta();
        m.setOwningPlayer(op);
        m.displayName(plain((leader ? "<gold>♛ " : "<white>") + TBRKUHC.esc(name)));

        Role r = plugin.roles().get(u);
        List<Component> lore = new ArrayList<>();
        lore.add(plain("<gray>Role: <white>" + (r == null ? "Belum memilih" : r.display)));
        lore.add(plain("<gray>Jabatan: <white>" + (leader ? "Leader" : "Anggota")));
        lore.add(plain("<gray>Status: " + (online != null ? "<green>Online" : "<red>Offline")));
        if (g.getPhase() != Game.Phase.LOBBY) {
            if (g.isAlive(u) && online != null) {
                lore.add(plain("<gray>HP: <red>" + (int) Math.ceil(online.getHealth()) + "/20"));
                if (online.getWorld().equals(viewer.getWorld()) && !u.equals(viewer.getUniqueId())) {
                    lore.add(plain("<gray>Jarak: <white>" + (int) viewer.getLocation().distance(online.getLocation()) + "m"));
                }
            } else {
                lore.add(plain("<red>Tereliminasi"));
            }
        }
        if (kickable) lore.add(plain("<red>Klik untuk mengeluarkan"));
        m.lore(lore);
        it.setItemMeta(m);
        return it;
    }

    public void openInvite(Player p) {
        InviteGui holder = new InviteGui();
        Inventory inv = Bukkit.createInventory(holder, 54, TBRKUHC.mm("<green><bold>Undang Pemain"));
        holder.inv = inv;

        int slot = 0;
        for (UUID u : plugin.game().participants()) {
            if (slot >= 45) break;
            if (u.equals(p.getUniqueId()) || plugin.teams().get(u) != null) continue;
            Player target = Bukkit.getPlayer(u);
            if (target == null) continue;
            ItemStack it = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta m = (SkullMeta) it.getItemMeta();
            m.setOwningPlayer(target);
            m.displayName(plain("<white>" + TBRKUHC.esc(target.getName())));
            Role r = plugin.roles().get(u);
            m.lore(List.of(plain("<gray>Role: <white>" + (r == null ? "Belum memilih" : r.display)),
                    plain("<green>Klik untuk mengundang")));
            it.setItemMeta(m);
            holder.targets.put(slot, u);
            inv.setItem(slot++, it);
        }
        if (slot == 0) {
            inv.setItem(22, button(Material.BARRIER, "<red>Tidak ada pemain yang bisa diundang",
                    "<gray>Semua pemain sudah punya tim"));
        }
        p.openInventory(inv);
    }

    // ---------- events ----------

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!isTeamItem(e.getItem())) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;

        Player p = e.getPlayer();
        Game g = plugin.game();
        UUID id = p.getUniqueId();
        if (!g.isParticipant(id)) {
            removeItems(p);
            return;
        }
        TeamManager.UTeam t = plugin.teams().get(id);
        if (t == null) {
            if (g.getPhase() != Game.Phase.LOBBY) return;
            plugin.teams().create(id);
            p.sendMessage(plugin.prefixed("<green>Tim dibuat! Pilih pemain untuk diundang."));
            openInvite(p);
        } else {
            openTeam(p);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getInventory().getHolder();
        if (h instanceof TeamGui || h instanceof InviteGui) e.setCancelled(true);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (isTeamItem(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        InventoryHolder h = e.getInventory().getHolder();

        if (h instanceof TeamGui tg) {
            e.setCancelled(true);
            if (e.getClickedInventory() != e.getView().getTopInventory()) return;
            teamClick(p, tg, e.getSlot());
            return;
        }
        if (h instanceof InviteGui ig) {
            e.setCancelled(true);
            if (e.getClickedInventory() != e.getView().getTopInventory()) return;
            UUID target = ig.targets.get(e.getSlot());
            if (target == null) return;
            Player t = Bukkit.getPlayer(target);
            if (t == null) return;
            String r = plugin.teams().invite(p, t);
            if (r != null) plugin.err(p, r);
            else plugin.ok(p, "Invite dikirim ke " + t.getName() + ".");
            p.closeInventory();
            return;
        }

        // item tim tidak boleh dipindah selama di lobby
        Game g = plugin.game();
        if (g.getPhase() == Game.Phase.LOBBY && g.isParticipant(p.getUniqueId())) {
            boolean moving = isTeamItem(e.getCurrentItem()) || isTeamItem(e.getCursor());
            if (!moving && e.getClick() == ClickType.NUMBER_KEY) {
                moving = isTeamItem(p.getInventory().getItem(e.getHotbarButton()));
            }
            if (moving) e.setCancelled(true);
        }
    }

    private void teamClick(Player p, TeamGui tg, int slot) {
        Game g = plugin.game();
        TeamManager.UTeam t = plugin.teams().get(p.getUniqueId());
        if (t == null || g.getPhase() != Game.Phase.LOBBY) return;
        boolean leader = t.leader.equals(p.getUniqueId());

        if (slot == 22) {
            Bukkit.getScheduler().runTask(plugin, () -> openInvite(p));
            return;
        }
        if (slot == 18) {
            plugin.teams().leave(p.getUniqueId());
            p.closeInventory();
            plugin.ok(p, "Kamu keluar dari tim.");
            return;
        }
        if (slot == 26 && leader) {
            plugin.teams().disband(t.id);
            p.closeInventory();
            plugin.ok(p, "Tim dibubarkan.");
            return;
        }
        UUID target = tg.members.get(slot);
        if (target != null && leader && !target.equals(p.getUniqueId())) {
            plugin.teams().leave(target);
            Player tp = Bukkit.getPlayer(target);
            if (tp != null) tp.sendMessage(plugin.prefixed("<red>Kamu dikeluarkan dari tim."));
            fillTeam(tg, p);
        }
    }
}
