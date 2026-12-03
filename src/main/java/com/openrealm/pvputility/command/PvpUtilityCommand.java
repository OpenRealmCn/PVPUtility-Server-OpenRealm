package com.openrealm.pvputility.command;

import com.openrealm.pvputility.PVPUtilityPlugin;
import com.openrealm.pvputility.api.UtilityItemModule;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Administrative command {@code /pvputil <give|list|reload>} automatically wired
 * to all registered {@link UtilityItemModule} instances.
 */
public class PvpUtilityCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUB_COMMANDS = Arrays.asList("give", "list", "reload");

    private final PVPUtilityPlugin plugin;

    public PvpUtilityCommand(PVPUtilityPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("pvputility.admin")) {
            sendPrefixed(sender, msg("no-permission", "§c你没有权限执行此操作。"));
            return true;
        }

        if (args.length == 0) {
            sendUsage(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "list":
                handleList(sender);
                return true;
            case "reload":
                plugin.reloadPluginConfig();
                sendPrefixed(sender, msg("reload-success", "§a配置与所有道具模块已成功重载。"));
                return true;
            case "give":
                handleGive(sender, label, args);
                return true;
            default:
                sendUsage(sender, label);
                return true;
        }
    }

    private void handleList(CommandSender sender) {
        sendPrefixed(sender, "§b已注册的 PVP 道具模块:");
        for (UtilityItemModule module : plugin.getModuleManager().getAllModules()) {
            String status = module.isEnabled() ? "§a启用" : "§c禁用";
            sender.sendMessage(" §8- §e" + module.getKey()
                    + " §7| §r" + module.getDisplayName()
                    + " §7| NBT: §f" + module.getNbtId()
                    + " §7| " + status);
        }
    }

    private void handleGive(CommandSender sender, String label, String[] args) {
        if (args.length < 3) {
            sendPrefixed(sender, "§e用法: /" + label + " give <玩家|@s|@a> <道具ID|all> [数量]");
            return;
        }

        List<Player> targets = resolveTargets(sender, args[1]);
        if (targets.isEmpty()) {
            sendPrefixed(sender, msg("player-not-found", "§c未找到在线玩家: §e%player%")
                    .replace("%player%", args[1]));
            return;
        }

        int amount = 1;
        if (args.length >= 4) {
            try {
                amount = Math.max(1, Math.min(64, Integer.parseInt(args[3])));
            } catch (NumberFormatException ignored) {
                amount = 1;
            }
        }

        String itemArg = args[2];
        if ("all".equalsIgnoreCase(itemArg)) {
            int count = plugin.getModuleManager().getAllModules().size();
            for (Player target : targets) {
                for (UtilityItemModule module : plugin.getModuleManager().getAllModules()) {
                    giveOrDrop(target, module.createItem(amount));
                }
                sendPrefixed(sender, msg("give-all-success", "§a已给予 §e%player% §a全部 §e%count% §a件道具 (每件 x%amount%)。")
                        .replace("%player%", target.getName())
                        .replace("%count%", String.valueOf(count))
                        .replace("%amount%", String.valueOf(amount)));
            }
            return;
        }

        UtilityItemModule module = plugin.getModuleManager().getByKey(itemArg);
        if (module == null) {
            sendPrefixed(sender, msg("unknown-item", "§c未知的道具 ID: §e%item%")
                    .replace("%item%", itemArg));
            return;
        }

        for (Player target : targets) {
            giveOrDrop(target, module.createItem(amount));
            sendPrefixed(sender, msg("give-success", "§a已给予 §e%player% §ax%amount% §r%item_name% §7(%nbt_id%)")
                    .replace("%player%", target.getName())
                    .replace("%amount%", String.valueOf(amount))
                    .replace("%item_name%", module.getDisplayName())
                    .replace("%nbt_id%", module.getNbtId()));
        }
    }

    private List<Player> resolveTargets(CommandSender sender, String token) {
        if ("@s".equalsIgnoreCase(token) || "@p".equalsIgnoreCase(token)) {
            if (sender instanceof Player) {
                return Collections.singletonList((Player) sender);
            }
            return Collections.emptyList();
        }
        if ("@a".equalsIgnoreCase(token)) {
            return new ArrayList<>(Bukkit.getOnlinePlayers());
        }
        Player exact = Bukkit.getPlayerExact(token);
        return exact != null ? Collections.singletonList(exact) : Collections.emptyList();
    }

    private void giveOrDrop(Player target, ItemStack stack) {
        Collection<ItemStack> overflow = target.getInventory().addItem(stack).values();
        for (ItemStack extra : overflow) {
            target.getWorld().dropItemNaturally(target.getLocation(), extra);
        }
    }

    private void sendUsage(CommandSender sender, String label) {
        sendPrefixed(sender, "§e用法: /" + label + " <give|list|reload>");
        sender.sendMessage(" §8- §e/" + label + " give <玩家> <道具ID|all> [数量]");
        sender.sendMessage(" §8- §e/" + label + " list");
        sender.sendMessage(" §8- §e/" + label + " reload");
    }

    private String msg(String path, String def) {
        return ChatColor.translateAlternateColorCodes('&', plugin.getConfig().getString("messages." + path, def));
    }

    private void sendPrefixed(CommandSender sender, String message) {
        String prefix = ChatColor.translateAlternateColorCodes('&',
                plugin.getConfig().getString("general.message-prefix", "§8[§bOutility§8] §r"));
        sender.sendMessage(prefix + message);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("pvputility.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            return filterPrefix(SUB_COMMANDS, args[0]);
        }
        if (args.length == 2 && "give".equalsIgnoreCase(args[0])) {
            List<String> names = new ArrayList<>();
            names.add("@s");
            names.add("@a");
            for (Player online : Bukkit.getOnlinePlayers()) {
                names.add(online.getName());
            }
            return filterPrefix(names, args[1]);
        }
        if (args.length == 3 && "give".equalsIgnoreCase(args[0])) {
            List<String> options = new ArrayList<>();
            options.add("all");
            options.addAll(plugin.getModuleManager().getModuleKeys());
            return filterPrefix(options, args[2]);
        }
        if (args.length == 4 && "give".equalsIgnoreCase(args[0])) {
            return filterPrefix(Arrays.asList("1", "4", "16", "64"), args[3]);
        }
        return Collections.emptyList();
    }

    private List<String> filterPrefix(List<String> candidates, String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String c : candidates) {
            if (c.toLowerCase(Locale.ROOT).startsWith(lower)) {
                result.add(c);
            }
        }
        return result;
    }
}
