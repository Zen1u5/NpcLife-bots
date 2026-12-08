package com.npclife;

import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.trait.SkinTrait;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Sign;
import org.bukkit.block.data.Ageable;
import org.bukkit.inventory.Inventory;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class NPCLife extends JavaPlugin implements Listener {
    private final Map<UUID, Selection> selections = new HashMap<>();
    private final Map<UUID, List<NPC>> npcGroups = new HashMap<>();
    private final Map<UUID, BukkitTask> wanderTasks = new HashMap<>();
    private final Set<UUID> paused = new HashSet<>();
    private final Map<UUID, Long> nextInteraction = new HashMap<>();
    private final Map<String, Long> signCooldowns = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (Bukkit.getPluginManager().getPlugin("Citizens") == null) {
            getLogger().severe("Citizens is required. Disabling NPCLife.");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("NPCLife enabled.");
    }

    @Override
    public void onDisable() {
        for (BukkitTask task : wanderTasks.values()) task.cancel();
        for (List<NPC> group : npcGroups.values()) removeGroup(group);
        wanderTasks.clear();
        npcGroups.clear();
    }

    @EventHandler
    public void onWandUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.BLAZE_ROD || !item.hasItemMeta()) return;
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasDisplayName() ||
                !ChatColor.stripColor(meta.getDisplayName()).equalsIgnoreCase("NPCLife Selection Wand")) return;

        if (event.getClickedBlock() == null) return;
        event.setCancelled(true);
        Location location = event.getClickedBlock().getLocation();
        Selection selection = selections.computeIfAbsent(player.getUniqueId(), id -> new Selection());
        if (event.getAction() == Action.LEFT_CLICK_BLOCK) {
            selection.pos1 = location;
            player.sendMessage(ChatColor.GREEN + "Position 1 set: " + coords(location));
        } else if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            selection.pos2 = location;
            player.sendMessage(ChatColor.GREEN + "Position 2 set: " + coords(location));
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use NPCLife commands.");
            return true;
        }
        if (!player.hasPermission("npclife.admin")) {
            player.sendMessage(ChatColor.RED + "You don't have permission.");
            return true;
        }
        if (args.length == 0) {
            help(player);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "wand" -> {
                ItemStack wand = new ItemStack(Material.BLAZE_ROD);
                ItemMeta meta = wand.getItemMeta();
                meta.setDisplayName(ChatColor.GOLD + "NPCLife Selection Wand");
                meta.setLore(List.of(ChatColor.GRAY + "Left-click a block: position 1",
                        ChatColor.GRAY + "Right-click a block: position 2"));
                wand.setItemMeta(meta);
                player.getInventory().addItem(wand).values().forEach(left ->
                        player.getWorld().dropItemNaturally(player.getLocation(), left));
                player.sendMessage(ChatColor.GREEN + "Selection wand given. Left-click and right-click two blocks.");
            }
            case "spawn" -> {
                if (args.length < 2) {
                    player.sendMessage(ChatColor.YELLOW + "Usage: /npclife spawn <amount>");
                    return true;
                }
                int amount;
                try { amount = Integer.parseInt(args[1]); }
                catch (NumberFormatException ex) {
                    player.sendMessage(ChatColor.RED + "Amount must be a number.");
                    return true;
                }
                spawnGroup(player, amount);
            }
            case "remove" -> {
                stopWandering(player.getUniqueId());
                List<NPC> group = npcGroups.remove(player.getUniqueId());
                if (group == null || group.isEmpty()) {
                    player.sendMessage(ChatColor.RED + "You don't have any NPCLife NPCs.");
                } else {
                    removeGroup(group);
                    player.sendMessage(ChatColor.GREEN + "Removed your NPCs.");
                }
            }
            case "pause" -> {
                if (!npcGroups.containsKey(player.getUniqueId())) {
                    player.sendMessage(ChatColor.RED + "Spawn NPCs first.");
                    return true;
                }
                paused.add(player.getUniqueId());
                player.sendMessage(ChatColor.GREEN + "NPC wandering paused.");
            }
            case "resume" -> {
                if (!npcGroups.containsKey(player.getUniqueId())) {
                    player.sendMessage(ChatColor.RED + "Spawn NPCs first.");
                    return true;
                }
                paused.remove(player.getUniqueId());
                player.sendMessage(ChatColor.GREEN + "NPC wandering resumed.");
            }
            case "amount" -> {
                if (args.length < 2) {
                    player.sendMessage(ChatColor.YELLOW + "Usage: /npclife amount <amount>");
                    return true;
                }
                player.sendMessage(ChatColor.GRAY + "To change the number, use /npclife remove then /npclife spawn <amount>.");
            }
            default -> help(player);
        }
        return true;
    }

    private void spawnGroup(Player player, int amount) {
        Selection selection = selections.get(player.getUniqueId());
        if (selection == null || selection.pos1 == null || selection.pos2 == null) {
            player.sendMessage(ChatColor.RED + "Select two positions first: /npclife wand");
            return;
        }
        if (!selection.pos1.getWorld().equals(selection.pos2.getWorld())) {
            player.sendMessage(ChatColor.RED + "Both positions must be in the same world.");
            return;
        }
        if (amount < 1 || amount > getConfig().getInt("max-npcs", 50)) {
            player.sendMessage(ChatColor.RED + "Choose an amount from 1 to " + getConfig().getInt("max-npcs", 50) + ".");
            return;
        }
        if (npcGroups.containsKey(player.getUniqueId()) && !npcGroups.get(player.getUniqueId()).isEmpty()) {
            player.sendMessage(ChatColor.RED + "Remove your current NPCs first with /npclife remove.");
            return;
        }

        List<String> skins = getConfig().getStringList("skin-pool");
        if (skins.isEmpty()) {
            player.sendMessage(ChatColor.RED + "Your skin-pool in config.yml is empty.");
            return;
        }

        List<NPC> group = new ArrayList<>();
        for (int i = 0; i < amount; i++) {
            String name = randomName();
            NPC npc = CitizensAPI.getNPCRegistry().createNPC(EntityType.PLAYER, name);
            String skin = skins.get(ThreadLocalRandom.current().nextInt(skins.size()));
            SkinTrait skinTrait = npc.getOrAddTrait(SkinTrait.class);
            skinTrait.setFetchDefaultSkin(true);
            skinTrait.setShouldUpdateSkins(true);
            skinTrait.setSkinName(skin, true);
            npc.data().setPersistent(NPC.Metadata.REMOVE_FROM_TABLIST, false);

            Location spawn = randomSurfaceLocation(selection);
            if (spawn != null && npc.spawn(spawn)) {
                npc.setProtected(true);
                group.add(npc);
                // Citizens skin fetching can finish after the NPC is created.
                // Re-apply the selected random profile after spawn so the skin is refreshed.
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if (npc.isSpawned()) {
                        SkinTrait refreshedSkin = npc.getOrAddTrait(SkinTrait.class);
                        refreshedSkin.setFetchDefaultSkin(true);
                        refreshedSkin.setShouldUpdateSkins(true);
                        refreshedSkin.setSkinName(skin, true);
                    }
                }, 20L);
            } else {
                CitizensAPI.getNPCRegistry().deregister(npc);
            }
        }
        npcGroups.put(player.getUniqueId(), group);
        paused.remove(player.getUniqueId());
        startWandering(player.getUniqueId(), group);
        player.sendMessage(ChatColor.GREEN + "Spawned " + group.size() + " NPCs. They'll wander around your selected area.");
    }

    private void startWandering(UUID owner, List<NPC> group) {
        stopWandering(owner);
        long interval = Math.max(1, getConfig().getLong("wander-interval-seconds", 4)) * 20L;
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (paused.contains(owner)) return;
            for (NPC npc : group) {
                if (!npc.isSpawned() || npc.getEntity() == null) continue;
                if (!npc.getNavigator().isNavigating()) {
                    Location destination = randomSurfaceLocation(selections.get(owner));
                    if (destination != null) npc.getNavigator().setTarget(destination);
                }
                if (getConfig().getBoolean("interactions-enabled", true)) {
                    performWorldInteraction(npc);
                }
            }
        }, 1L, interval);
        wanderTasks.put(owner, task);
    }


    // NPCs can tend mature crops, store gathered items in nearby chests,
    // and read nearby signs aloud as simple in-world messages.
    private void performWorldInteraction(NPC npc) {
        if (!(npc.getEntity() instanceof Player citizen)) return;
        long now = System.currentTimeMillis();
        long interval = Math.max(2, getConfig().getLong("interaction-interval-seconds", 8)) * 1000L;
        if (now < nextInteraction.getOrDefault(npc.getUniqueId(), 0L)) return;
        Location origin = citizen.getLocation();
        World world = origin.getWorld();
        if (world == null) return;

        for (int x = -2; x <= 2; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -2; z <= 2; z++) {
                    Block block = world.getBlockAt(origin.getBlockX() + x,
                            origin.getBlockY() + y, origin.getBlockZ() + z);
                    if (!(block.getBlockData() instanceof Ageable crop)
                            || crop.getAge() < crop.getMaximumAge()) continue;
                    Material harvest = switch (block.getType()) {
                        case WHEAT -> Material.WHEAT;
                        case CARROTS -> Material.CARROT;
                        case POTATOES -> Material.POTATO;
                        case BEETROOTS -> Material.BEETROOT;
                        case NETHER_WART -> Material.NETHER_WART;
                        default -> null;
                    };
                    if (harvest == null) continue;
                    crop.setAge(0);
                    block.setBlockData(crop);
                    citizen.getInventory().addItem(new ItemStack(harvest, 1));
                    citizen.swingMainHand();
                    nextInteraction.put(npc.getUniqueId(), now + interval);
                    return;
                }
            }
        }

        if (!citizen.getInventory().isEmpty()) {
            for (int x = -3; x <= 3; x++) {
                for (int y = -2; y <= 2; y++) {
                    for (int z = -3; z <= 3; z++) {
                        Block block = world.getBlockAt(origin.getBlockX() + x,
                                origin.getBlockY() + y, origin.getBlockZ() + z);
                        if (!(block.getState() instanceof Chest chest)) continue;
                        Inventory storage = chest.getBlockInventory();
                        boolean moved = false;
                        for (int slot = 0; slot < citizen.getInventory().getStorageContents().length; slot++) {
                            ItemStack item = citizen.getInventory().getItem(slot);
                            if (item == null || item.getType().isAir()) continue;
                            Map<Integer, ItemStack> leftover = storage.addItem(item.clone());
                            if (leftover.isEmpty()) {
                                citizen.getInventory().setItem(slot, null);
                                moved = true;
                            } else if (leftover.size() == 1) {
                                citizen.getInventory().setItem(slot, leftover.values().iterator().next());
                                moved = true;
                            }
                        }
                        if (moved) {
                            citizen.swingMainHand();
                            nextInteraction.put(npc.getUniqueId(), now + interval);
                            return;
                        }
                    }
                }
            }
        }

        for (int x = -3; x <= 3; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -3; z <= 3; z++) {
                    Block block = world.getBlockAt(origin.getBlockX() + x,
                            origin.getBlockY() + y, origin.getBlockZ() + z);
                    if (!(block.getState() instanceof Sign sign)) continue;
                    String key = world.getUID() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
                    if (now < signCooldowns.getOrDefault(key, 0L)) continue;
                    for (int line = 0; line < 4; line++) {
                        String message = ChatColor.stripColor(sign.getLine(line)).trim();
                        if (message.isEmpty()) continue;
                        Bukkit.broadcastMessage(ChatColor.GRAY + "[" + npc.getName() + "] " + message);
                        signCooldowns.put(key, now + 30000L);
                        nextInteraction.put(npc.getUniqueId(), now + interval);
                        return;
                    }
                }
            }
        }
    }

    private Location randomSurfaceLocation(Selection selection) {
        if (selection == null || selection.pos1 == null || selection.pos2 == null) return null;
        World world = selection.pos1.getWorld();
        int minX = Math.min(selection.pos1.getBlockX(), selection.pos2.getBlockX());
        int maxX = Math.max(selection.pos1.getBlockX(), selection.pos2.getBlockX());
        int minZ = Math.min(selection.pos1.getBlockZ(), selection.pos2.getBlockZ());
        int maxZ = Math.max(selection.pos1.getBlockZ(), selection.pos2.getBlockZ());

        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < 12; attempt++) {
            int x = random.nextInt(minX, maxX + 1);
            int z = random.nextInt(minZ, maxZ + 1);
            Block ground = world.getHighestBlockAt(x, z);
            if (!ground.getType().isSolid()) continue;
            Block feet = ground.getRelative(0, 1, 0);
            Block head = ground.getRelative(0, 2, 0);
            if (!feet.isPassable() || !head.isPassable()) continue;
            return feet.getLocation().add(0.5, 0, 0.5);
        }
        return null;
    }

    private void stopWandering(UUID owner) {
        BukkitTask task = wanderTasks.remove(owner);
        if (task != null) task.cancel();
    }

    private void removeGroup(List<NPC> group) {
        for (NPC npc : group) {
            if (npc.isSpawned()) npc.despawn();
            CitizensAPI.getNPCRegistry().deregister(npc);
        }
        group.clear();
    }

    private String randomName() {
        String chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_";
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int length = random.nextInt(5, 11);
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < length; i++) name.append(chars.charAt(random.nextInt(chars.length())));
        return name.toString();
    }

    private String coords(Location l) {
        return l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ();
    }

    private void help(Player player) {
        player.sendMessage(ChatColor.GOLD + "NPCLife commands:");
        player.sendMessage(ChatColor.YELLOW + "/npclife wand " + ChatColor.GRAY + "- get selection wand");
        player.sendMessage(ChatColor.YELLOW + "/npclife spawn <amount> " + ChatColor.GRAY + "- spawn random player NPCs");
        player.sendMessage(ChatColor.YELLOW + "/npclife pause|resume");
        player.sendMessage(ChatColor.YELLOW + "/npclife remove");
    }

    private static final class Selection {
        Location pos1;
        Location pos2;
    }
}
