package com.mythicpowers.gui;

import io.papermc.paper.math.Position;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Fallen Star's blast opens a clearing (3.1.0): in a forest, a cave or a small house nobody could see their own roll, because trees and walls stood in
 * front of it. So what is between a player and their star is gone when it hits the ground, and back when the roll is over. That is only so in their own
 * game: on the server not one block changes, and nobody else sees it. They can't walk while they roll, so they never bump into what isn't there.
 */
final class Clearing {

    /** How high it is, over the ground they stand on. */
    static final double HIGH = 7.5;

    private final Player player;
    private final World world;
    private final List<Block> blocks = new ArrayList<>();
    /** The lowest blocks that go: right over the ground they stand on. */
    final int floor;

    /** @param stand where they stand, ahead and right as they look, far: how far away the star comes down */
    Clearing(Player player, Location stand, Vector ahead, Vector right, double far) {
        this.player = player;
        this.world = stand.getWorld();
        this.floor = (int) Math.floor(stand.getY() - 1e-3) + 1;
        int reach = (int) Math.ceil(far + 5), bx = stand.getBlockX(), bz = stand.getBlockZ();
        for (int x = bx - reach; x <= bx + reach; x++) for (int z = bz - reach; z <= bz + reach; z++) {
            double dx = x + 0.5 - stand.getX(), dz = z + 0.5 - stand.getZ();
            double on = dx * ahead.getX() + dz * ahead.getZ(), side = Math.abs(dx * right.getX() + dz * right.getZ());
            // (it opens like a fan, from them to behind the star)
            if (on < -0.8 || on > far + 3.6 || side > Math.min(5.6, 1.4 + 0.9 * Math.max(0, on))) continue;
            boolean own = Math.abs(dx) < 0.85 && Math.abs(dz) < 0.85;
            double high = Math.min(HIGH, 3 + 1.1 * Math.max(0, on));
            for (int y = floor; y < floor + high && y < world.getMaxHeight(); y++) {
                // (what they stand in themselves stays: a ladder, water, a web)
                if (own && y < floor + 2) continue;
                Block b = world.getBlockAt(x, y, z);
                if (b.getType().isAir() || wet(b)) continue;
                // (a sign or a chest would come back without its words)
                if (b.getState(false) instanceof TileState) continue;
                blocks.add(b);
            }
        }
    }

    /** Water, lava and what grows in it stay: without them there would be holes of air in the sea. */
    private static boolean wet(Block b) {
        if (b.isLiquid() || b.getBlockData() instanceof Waterlogged w && w.isWaterlogged()) return true;
        String name = b.getType().name();
        return name.startsWith("KELP") || name.endsWith("SEAGRASS") || name.equals("BUBBLE_COLUMN");
    }

    boolean empty() { return blocks.isEmpty(); }

    /** The solid ones that go: some of them fly away. */
    List<Block> solid() { return blocks.stream().filter(b -> !b.isPassable() && b.getType().isItem()).toList(); }

    /** They are gone (also once more, if the server sent one of them again). */
    void open() {
        if (blocks.isEmpty()) return;
        BlockData air = Bukkit.createBlockData(Material.AIR);
        Map<Position, BlockData> all = new HashMap<>();
        for (Block b : blocks) all.put(Position.block(b.getX(), b.getY(), b.getZ()), air);
        player.sendMultiBlockChange(all);
    }

    /** They are back, as they are on the server by now. */
    void close() {
        if (blocks.isEmpty()) return;
        // (in another world they don't see these places anymore, and get them new when they come back)
        if (player.isOnline() && player.getWorld() == world) {
            Map<Position, BlockData> all = new HashMap<>();
            for (Block b : blocks) if (world.isChunkLoaded(b.getX() >> 4, b.getZ() >> 4)) all.put(Position.block(b.getX(), b.getY(), b.getZ()), b.getBlockData());
            player.sendMultiBlockChange(all);
        }
        blocks.clear();
    }
}
