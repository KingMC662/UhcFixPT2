package me.tbrk.uhc;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** /tc <pesan> mengirim ke tim; /tc saja menyalakan atau mematikan mode team chat. */
public final class TeamChat implements Listener, CommandExecutor {

    private final TBRKUHC plugin;
    private final Set<UUID> on = ConcurrentHashMap.newKeySet();
    private final Set<UUID> spies = ConcurrentHashMap.newKeySet();

    public TeamChat(TBRKUHC plugin) {
        this.plugin = plugin;
    }

    public void remove(UUID id) {
        on.remove(id);
    }

    public void clear() {
        on.clear();
    }

    /** Admin mengintip semua team chat. Return status baru. */
    public boolean toggleSpy(UUID admin) {
        if (spies.remove(admin)) return false;
        spies.add(admin);
        return true;
    }

    private String canUse(Player p) {
        Game g = plugin.game();
        if (!plugin.getConfig().getBoolean("team-chat.enabled", true)) return "Team chat dimatikan.";
        if (!g.isEnabled() || !g.isTeamMode()) return "Team chat hanya aktif di mode team.";
        if (!g.isParticipant(p.getUniqueId())) return "Kamu harus /uhc join dulu.";
        if (plugin.teams().get(p.getUniqueId()) == null) return "Kamu belum punya tim.";
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.err(sender, "Hanya untuk pemain.");
            return true;
        }
        String problem = canUse(p);
        if (problem != null) {
            plugin.err(p, problem);
            return true;
        }
        if (args.length == 0) {
            if (on.remove(p.getUniqueId())) {
                plugin.ok(p, "Team chat: OFF (pesanmu kembali ke chat umum).");
            } else {
                on.add(p.getUniqueId());
                plugin.ok(p, "Team chat: ON (semua pesanmu masuk ke tim). Ketik /tc lagi untuk mematikan.");
            }
            return true;
        }
        send(p, String.join(" ", args));
        return true;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (!on.contains(p.getUniqueId())) return;
        e.setCancelled(true);
        String msg = PlainTextComponentSerializer.plainText().serialize(e.message());
        Bukkit.getScheduler().runTask(plugin, () -> {
            String problem = canUse(p);
            if (problem != null) {
                on.remove(p.getUniqueId());
                plugin.err(p, problem + " Team chat dimatikan.");
                return;
            }
            send(p, msg);
        });
    }

    private void send(Player from, String msg) {
        TeamManager.UTeam t = plugin.teams().get(from.getUniqueId());
        if (t == null) return;

        String fmt = plugin.getConfig().getString("team-chat.format", "&b[TIM] &f{player}&7: &f{message}");
        Component line = TBRKUHC.mm(fmt.replace("{player}", TBRKUHC.esc(from.getName()))
                .replace("{message}", TBRKUHC.esc(msg)));

        Set<UUID> sent = new HashSet<>();
        for (UUID u : t.members) {
            Player m = Bukkit.getPlayer(u);
            if (m != null) {
                m.sendMessage(line);
                sent.add(u);
            }
        }
        for (UUID s : spies) {
            if (sent.contains(s)) continue;
            Player admin = Bukkit.getPlayer(s);
            if (admin != null && admin.hasPermission("uhc.admin")) {
                admin.sendMessage(TBRKUHC.mm("<dark_gray>[SPY T" + t.id + "] ").append(line));
            }
        }
    }
}
