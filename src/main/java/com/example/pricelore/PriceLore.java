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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class PriceLore extends JavaPlugin {

    // key = material name lowercase, bina "_" ya "-" (jaise "diamondblock")
    private volatile Map<String, Double> prices = new ConcurrentHashMap<>();
    private File worthFile;
    private volatile long lastModified = -1;
    private volatile long lastCheck = 0;

    @Override
    public void onEnable() {
        worthFile = new File(getDataFolder().getParentFile(), "Essentials/worth.yml");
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

        String key = item.getType().getName().getKey().toLowerCase().replace("_", "").replace("-", "");
        Double unit = prices.get(key);
        if (unit == null) return item;

        double total = unit * item.getAmount();

        ItemStack copy = item.copy();
        Optional<ItemLore> existing = copy.getComponent(ComponentTypes.LORE);
        List<Component> lines = existing.map(l -> new ArrayList<>(l.getLines())).orElseGet(ArrayList::new);

        lines.add(Component.text("Price (1): $" + fmt(unit), NamedTextColor.GREEN)
                .decoration(TextDecoration.ITALIC, false));
        lines.add(Component.text("Total (x" + item.getAmount() + "): $" + fmt(total), NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false));

        copy.setComponent(ComponentTypes.LORE, new ItemLore(lines));
        return copy;
    }

    private static String fmt(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /** worth.yml badli ho (jaise /setworth se) to 5 sec ke andar dobara padh leta hai. */
    private void refreshIfChanged() {
        long now = System.currentTimeMillis();
        if (now - lastCheck < 5000) return;
        lastCheck = now;
        if (worthFile.exists() && worthFile.lastModified() != lastModified) loadPrices();
    }

    private void loadPrices() {
        Map<String, Double> map = new ConcurrentHashMap<>();
        if (!worthFile.exists()) {
            getLogger().warning("Essentials/worth.yml nahi mili: " + worthFile.getPath());
            prices = map;
            return;
        }
        lastModified = worthFile.lastModified();
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(worthFile);
        ConfigurationSection sec = yml.getConfigurationSection("worth");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                double val;
                if (sec.isConfigurationSection(k)) {
                    ConfigurationSection sub = sec.getConfigurationSection(k);
                    if (sub.getKeys(false).isEmpty()) continue;
                    val = sub.getDouble(sub.getKeys(false).iterator().next(), -1);
                } else {
                    val = sec.getDouble(k, -1);
                }
                if (val >= 0) map.put(k.toLowerCase().replace("_", "").replace("-", ""), val);
            }
        }
        prices = map;
        getLogger().info("Loaded " + map.size() + " item prices from worth.yml");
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
