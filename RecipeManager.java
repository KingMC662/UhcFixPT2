package me.tbrk.uhc;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;

import java.util.ArrayList;
import java.util.List;

/** Resep craft khusus UHC: Experience Bottle, Golden Apple (4 gold ingot), Anvil (7 iron ingot). */
public final class RecipeManager {

    private final TBRKUHC plugin;
    private final List<NamespacedKey> keys = new ArrayList<>();

    public RecipeManager(TBRKUHC plugin) {
        this.plugin = plugin;
    }

    public void register() {
        unregister();

        if (plugin.getConfig().getBoolean("recipes.xp-bottle", true)) {
            int amount = Math.max(1, plugin.getConfig().getInt("recipes.xp-bottle-amount", 1));
            NamespacedKey key = new NamespacedKey(plugin, "xp_bottle");
            ShapedRecipe r = new ShapedRecipe(key, new ItemStack(Material.EXPERIENCE_BOTTLE, amount));
            r.shape(" L ", "LBL", " L ");
            r.setIngredient('L', Material.LAPIS_LAZULI);
            r.setIngredient('B', Material.GLASS_BOTTLE);
            add(r, key);
        }

        if (plugin.getConfig().getBoolean("recipes.golden-apple", true)) {
            NamespacedKey key = new NamespacedKey(plugin, "golden_apple_plus");
            ShapedRecipe r = new ShapedRecipe(key, new ItemStack(Material.GOLDEN_APPLE));
            r.shape(" G ", "GAG", " G ");
            r.setIngredient('G', Material.GOLD_INGOT);
            r.setIngredient('A', Material.APPLE);
            add(r, key);
        }

        if (plugin.getConfig().getBoolean("recipes.anvil", true)) {
            NamespacedKey key = new NamespacedKey(plugin, "anvil_ingot");
            ShapedRecipe r = new ShapedRecipe(key, new ItemStack(Material.ANVIL));
            r.shape("III", " I ", "III");
            r.setIngredient('I', Material.IRON_INGOT);
            add(r, key);
        }

        for (Player p : Bukkit.getOnlinePlayers()) discover(p);
    }

    private void add(ShapedRecipe r, NamespacedKey key) {
        if (Bukkit.addRecipe(r)) keys.add(key);
    }

    public void unregister() {
        for (NamespacedKey k : keys) Bukkit.removeRecipe(k);
        keys.clear();
    }

    public void discover(Player p) {
        if (!keys.isEmpty()) p.discoverRecipes(keys);
    }
}
