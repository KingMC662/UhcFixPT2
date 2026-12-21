package me.tbrk.uhc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TBRKUHC extends JavaPlugin {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final Pattern HEX = Pattern.compile("&#([0-9a-fA-F]{6})");
    private static final Pattern LEGACY = Pattern.compile("&([0-9a-fA-Fk-oK-OrR])");

    private TeamManager teams;
    private Game game;
    private RoleManager roles;
    private BoardManager boards;
    private InventoryStore inventories;
    private RecipeManager recipes;
    private TeamUi teamUi;
    private TeamChat teamChat;
    private WorldManager worlds;
    private JoinItem joinItem;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getConfig().options().copyDefaults(true);
        saveConfig();

        teams = new TeamManager(this);
        game = new Game(this);
        roles = new RoleManager(this);
        inventories = new InventoryStore(this);
        recipes = new RecipeManager(this);
        teamUi = new TeamUi(this);
        teamChat = new TeamChat(this);
        worlds = new WorldManager(this);
        joinItem = new JoinItem(this);
        boards = new BoardManager(this);

        UHCCommand uhc = new UHCCommand(this);
        getCommand("uhc").setExecutor(uhc);
        getCommand("uhc").setTabCompleter(uhc);
        getCommand("team").setExecutor(new TeamCommand(this));
        getCommand("tc").setExecutor(teamChat);

        getServer().getPluginManager().registerEvents(new GameListener(this), this);
        getServer().getPluginManager().registerEvents(new FeatureListener(this), this);
        getServer().getPluginManager().registerEvents(new PassiveListener(this), this);
        getServer().getPluginManager().registerEvents(roles, this);
        getServer().getPluginManager().registerEvents(teamUi, this);
        getServer().getPluginManager().registerEvents(teamChat, this);
        getServer().getPluginManager().registerEvents(joinItem, this);

        boards.start();
        teamUi.start();
        worlds.init();
        joinItem.refreshAll();
        if (game.isEnabled()) recipes.register();
        getLogger().info("TBRK UHC aktif. Status UHC: " + (game.isEnabled() ? "ON" : "OFF"));
    }

    @Override
    public void onDisable() {
        if (boards != null) boards.stop();
        if (teamUi != null) teamUi.stop();
        if (recipes != null) recipes.unregister();
        if (game != null) game.shutdown();
    }

    public void reloadAll() {
        reloadConfig();
        boards.reload();
        if (game.isEnabled()) recipes.register(); else recipes.unregister();
    }

    public Game game() { return game; }
    public TeamManager teams() { return teams; }
    public RoleManager roles() { return roles; }
    public BoardManager boards() { return boards; }
    public InventoryStore inventories() { return inventories; }
    public RecipeManager recipes() { return recipes; }
    public TeamUi teamUi() { return teamUi; }
    public TeamChat teamChat() { return teamChat; }
    public WorldManager worlds() { return worlds; }
    public JoinItem joinItem() { return joinItem; }

    // ---------- teks: MiniMessage + kode warna & ----------

    public static Component mm(String s) {
        return MM.deserialize(convertAmp(s));
    }

    public static String esc(String s) {
        return MM.escapeTags(s);
    }

    static String convertAmp(String s) {
        if (s == null) return "";
        if (s.indexOf('&') < 0) return s;
        s = HEX.matcher(s).replaceAll("<#$1>");
        Matcher m = LEGACY.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            char c = Character.toLowerCase(m.group(1).charAt(0));
            m.appendReplacement(sb, Matcher.quoteReplacement(tag(c)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String tag(char c) {
        return switch (c) {
            case '0' -> "<black>";
            case '1' -> "<dark_blue>";
            case '2' -> "<dark_green>";
            case '3' -> "<dark_aqua>";
            case '4' -> "<dark_red>";
            case '5' -> "<dark_purple>";
            case '6' -> "<gold>";
            case '7' -> "<gray>";
            case '8' -> "<dark_gray>";
            case '9' -> "<blue>";
            case 'a' -> "<green>";
            case 'b' -> "<aqua>";
            case 'c' -> "<red>";
            case 'd' -> "<light_purple>";
            case 'e' -> "<yellow>";
            case 'f' -> "<white>";
            case 'k' -> "<obfuscated>";
            case 'l' -> "<bold>";
            case 'm' -> "<strikethrough>";
            case 'n' -> "<underlined>";
            case 'o' -> "<italic>";
            default -> "<reset>";
        };
    }

    // ---------- helper pesan dan suara ----------

    public Component prefixed(String s) {
        return mm("<red><bold>TBRK UHC</bold></red> <dark_gray>»</dark_gray> <gray>" + s);
    }

    public void broadcast(String s) { getServer().broadcast(prefixed(s)); }
    public void ok(CommandSender to, String s) { to.sendMessage(prefixed("<green>" + s)); }
    public void err(CommandSender to, String s) { to.sendMessage(prefixed("<red>" + s)); }

    /** Putar suara dari config (sounds.<name>); string kosong = dimatikan. */
    public void sound(Player p, String name, String def, float pitch) {
        String key = getConfig().getString("sounds." + name, def);
        if (key == null || key.isBlank()) return;
        p.playSound(p.getLocation(), key, 1f, pitch);
    }
}
