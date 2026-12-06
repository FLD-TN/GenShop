package com.dex.genshop;

import com.dex.gencore.config.Cfg;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Logger;

/**
 * {@code shop.yml}: categories shown as tabs of the Cửa hàng group. A category lists every generator, pickaxe or
 * protection block ({@code type: GENERATORS / PICKAXES / PROTECTION}) or its own {@code entries}. Each category
 * has a weekly discount table: {@code discount: {1: 0, 2: 10, 4: 27}} = 27% off from week 4 on.
 */
public final class ShopConfig {

    public enum CategoryType { GENERATORS, PICKAXES, PROTECTION, TURRETS, ITEMS }

    public enum Kind { CORE, BEACON_PERSONAL, BEACON_CLAN, ITEM, GENERATOR, PICKAXE, PROTECTION, OFFLINE_TOKEN, SELL_WAND }

    /** A vanilla item (or a special one: core, beacons). {@code enchants} keys are enchantment keys. */
    public record Entry(String id, Kind kind, Material material, int amount, double price, String name,
                        List<String> lore, Map<String, Integer> enchants, int unlockWeek, String potion,
                        String label, List<String> effects, String color, int fireworkPower, String accent,
                        boolean quantity) {
    }

    public record Category(String id, CategoryType type, String name, Material icon, List<String> description,
                           TreeMap<Integer, Double> discount, List<Entry> entries) {

        /** Percent off in a week (the highest table key not above it); 0 while discounts are off. */
        public double discount(int week) {
            if (!discounts) return 0;
            Map.Entry<Integer, Double> e = discount.floorEntry(week);
            return e == null ? 0 : Math.max(0, Math.min(100, e.getValue()));
        }

        public double price(double base, int week) {
            return base * (100 - discount(week)) / 100.0;
        }
    }

    private final Map<String, Category> categories;

    private ShopConfig(Map<String, Category> categories) {
        this.categories = Collections.unmodifiableMap(categories);
    }

    /** {@code discounts.enabled} of config.yml: off = every shop sells at the base price (B71). */
    public static volatile boolean discounts;

    public static ShopConfig from(Cfg cfg, Logger log) {
        Map<String, Category> out = new LinkedHashMap<>();
        for (String id : cfg.keys("categories")) {
            Cfg c = cfg.section("categories." + id);
            if (c == null) continue;
            CategoryType type;
            try {
                type = CategoryType.valueOf(c.str("type", "ITEMS").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                log.warning("[shop.yml] " + id + ": unknown type " + c.str("type", "") + ", using ITEMS");
                type = CategoryType.ITEMS;
            }
            TreeMap<Integer, Double> discount = new TreeMap<>();
            Cfg d = c.section("discount");
            if (d != null) {
                for (String week : d.keys()) {
                    try {
                        discount.put(Integer.parseInt(week.trim()), d.num(week, 0));
                    } catch (NumberFormatException ignored) {
                        log.warning("[shop.yml] " + id + ": discount week '" + week + "' is not a number");
                    }
                }
            }
            List<Entry> entries = new ArrayList<>();
            if (type == CategoryType.ITEMS) {
                for (String eid : c.keys("entries")) {
                    Cfg e = c.section("entries." + eid);
                    if (e == null) continue;
                    Kind kind;
                    try {
                        kind = Kind.valueOf(e.str("kind", "ITEM").toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException ex) {
                        log.warning("[shop.yml] " + id + "." + eid + ": unknown kind, skipped");
                        continue;
                    }
                    Material m = Material.matchMaterial(e.str("material", "STONE").toUpperCase(Locale.ROOT));
                    if (kind == Kind.ITEM && m == null) {
                        log.warning("[shop.yml] " + id + "." + eid + ": unknown material " + e.str("material", "")
                                + " (not in this Minecraft version?), skipped");
                        continue;
                    }
                    Map<String, Integer> enchants = new LinkedHashMap<>();
                    Cfg en = e.section("enchants");
                    if (en != null) for (String k : en.keys()) enchants.put(k, en.integer(k, 1));
                    entries.add(new Entry(eid, kind, m == null ? Material.STONE : m, Math.max(1, e.integer("amount", 1)),
                            Math.max(0, e.num("price", 0)), e.str("name", ""), e.list("lore"), enchants,
                            Math.max(1, e.integer("unlock-week", 1)), e.str("potion", ""), e.str("label", ""),
                            e.list("effects"), e.str("color", ""), e.integer("firework-power", 0), e.str("accent", ""),
                            e.bool("quantity", false)));
                }
            }
            Material icon = Material.matchMaterial(c.str("icon", "CHEST").toUpperCase(Locale.ROOT));
            out.put(id, new Category(id, type, c.str("name", id), icon == null ? Material.CHEST : icon,
                    c.list("description"), discount, Collections.unmodifiableList(entries)));
        }
        return new ShopConfig(out);
    }

    public Category category(String id) {
        return categories.get(id);
    }

    public java.util.Collection<Category> categories() {
        return categories.values();
    }

    /** Enchantment by key ({@code sharpness} or {@code minecraft:sharpness}), {@code null} when unknown. */
    public static Enchantment enchantment(String key) {
        NamespacedKey k = NamespacedKey.fromString(key.toLowerCase(Locale.ROOT));
        return k == null ? null : Registry.ENCHANTMENT.get(k);
    }
}
