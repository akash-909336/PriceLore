package com.example.pricelore;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemLore;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class PriceLore extends JavaPlugin {

    private record Price(double buy, double sell) {}

    // key = material, lowercase (jaise "oak_log")
    private volatile Map<String, Price> prices = Map.of();
    private File shopsDir;
    private volatile long stamp = -1;
    private volatile long lastCheck = 0;

    @Override
    public void onEnable() {
        shopsDir = new File(getDataFolder().getParentFile(), "EconomyShopGUI/shops");
        loadPrices();

        PacketListenerAbstract listener = new PacketListenerAbstract(PacketListenerPriority.HIGH) {
            @Override
            public void onPacketSend(PacketSendEvent event) {
                var type = event.getPacketType();
                if (type != PacketType.Play.Server.SET_SLOT
                        && type != PacketType.Play.Server.WINDOW_ITEMS) return;

                Player player = event.getUser() == null ? null : Bukkit.getPlayer(event.getUser().getUUID());
                if (player == null || player.getGameMode() == GameMode.CREATIVE) return;

                refreshIfChanged();

                if (type == PacketType.Play.Server.SET_SLOT) {
                    WrapperPlayServerSetSlot w = new WrapperPlayServerSetSlot(event);
                    w.setItem(addPrice(w.getItem()));
                    event.markForReEncode(true);
                } else {
                    WrapperPlayServerWindowItems w = new WrapperPlayServerWindowItems(event);
                    List<ItemStack> items = new ArrayList<>(w.getItems());
                    items.replaceAll(PriceLore.this::addPrice);
                    w.setItems(items);
                    event.markForReEncode(true);
                }
            }
        };
        PacketEvents.getAPI().getEventManager().registerListener(listener);
    }

    private ItemStack addPrice(ItemStack item) {
        if (item == null || item.isEmpty()) return item;

        Price p = prices.get(item.getType().getName().getKey().toLowerCase(Locale.ROOT));
        if (p == null) return item;

        int amt = item.getAmount();
        ItemStack copy = item.copy();
        Optional<ItemLore> existing = copy.getComponent(ComponentTypes.LORE);
        List<Component> lines = existing.map(l -> new ArrayList<>(l.getLines())).orElseGet(ArrayList::new);

        if (p.buy() > 0) {
            lines.add(Component.text("Buy: $" + fmt(p.buy() * amt),
                    NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
        }
        if (p.sell() > 0) {
            lines.add(Component.text("Sell: $" + fmt(p.sell() * amt),
                    NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        }

        copy.setComponent(ComponentTypes.LORE, new ItemLore(lines));
        return copy;
    }

    private static String fmt(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private long currentStamp() {
        File[] files = shopsDir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) return 0;
        long s = files.length;
        for (File f : files) s += f.lastModified();
        return s;
    }

    /** Shop files badli hon to 5 sec ke andar dobara padh leta hai. */
    private void refreshIfChanged() {
        long now = System.currentTimeMillis();
        if (now - lastCheck < 5000) return;
        lastCheck = now;
        if (currentStamp() != stamp) loadPrices();
    }

    private static double num(ConfigurationSection s, String key) {
        Object o = s.get(key);
        return o instanceof Number n ? n.doubleValue() : -1;
    }

    private void loadPrices() {
        Map<String, Price> map = new HashMap<>();
        File[] files = shopsDir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null || files.length == 0) {
            getLogger().warning("EconomyShopGUI/shops me koi .yml file nahi mili: " + shopsDir.getPath());
            prices = map;
            return;
        }
        stamp = currentStamp();

        for (File f : files) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            ConfigurationSection pages = y.getConfigurationSection("pages");
            if (pages == null) continue;
            for (String pk : pages.getKeys(false)) {
                ConfigurationSection page = pages.getConfigurationSection(pk);
                if (page == null) continue;
                ConfigurationSection items = page.getConfigurationSection("items");
                if (items == null) continue;
                for (String ik : items.getKeys(false)) {
                    ConfigurationSection it = items.getConfigurationSection(ik);
                    if (it == null) continue;
                    String mat = it.getString("material");
                    if (mat == null) continue;
                    double buy = num(it, "buy");
                    double sell = num(it, "sell");
                    if (buy <= 0 && sell <= 0) continue;
                    map.putIfAbsent(mat.toLowerCase(Locale.ROOT), new Price(buy, sell));
                }
            }
        }
        prices = map;
        getLogger().info("Loaded " + map.size() + " item prices from " + files.length + " shop files");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            loadPrices();
            sender.sendMessage("PriceLore: " + prices.size() + " prices reloaded.");
            return true;
        }
        return false;
    }
}
