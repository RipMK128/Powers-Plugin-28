package com.mythicpowers.gui;

import com.mythicpowers.MythicPowers;
import com.mythicpowers.fx.Fx;
import com.mythicpowers.fx.Sounds;
import com.mythicpowers.power.Power;
import com.mythicpowers.power.Rarity;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * The Fallen Star (StarRoll) for players whose game can't show it in the world: Bedrock Edition and Java before 1.19.4 (ParticleView). It plays in
 * the middle of their screen, by the same rules: a star comes closer, three hits break its shell, and every hit after that either breaks it or
 * makes it rarer. Then the powers of that rarity flash past until one stays.
 */
final class StarScreen extends BukkitRunnable implements RollAnimation {

    private enum Phase { FALL, READY, HIT, HOLD, CHOOSE, LOCKED }

    private static final TextColor ROCK = TextColor.color(0x6B6678);
    private static final TextColor LIGHT = TextColor.color(0xFFE9AE);
    private static final String[] COMES = {"·", "·", "✧", "✦", "✦ ✦", "★"};
    private static final int[] PACE = {2, 2, 2, 3, 3, 4, 5, 6, 8, 11};

    private final MythicPowers plugin;
    private final RollManager manager;
    private final Player player;
    private final Power result;
    private final boolean interactive;
    private final boolean skippable;

    private Phase phase = Phase.FALL;
    private int tick;
    private int hits;
    private Rarity shown;
    private List<Power> flashes = List.of();
    private int flash = -1;
    private int next;

    StarScreen(MythicPowers plugin, RollManager manager, Player player, Power result) {
        this.plugin = plugin;
        this.manager = manager;
        this.player = player;
        this.result = result;
        this.interactive = plugin.getConfig().getBoolean("roll.interactive", true);
        this.skippable = plugin.getConfig().getBoolean("roll.skippable", true);
    }

    @Override
    public Player player() { return player; }

    @Override
    public void begin() {
        sound(Sound.ITEM_TRIDENT_RIPTIDE_3, 1f, 1f);
        runTaskTimer(plugin, 1L, 1L);
    }

    @Override
    public void press() {
        if (interactive && phase == Phase.READY && tick >= 2) strike();
    }

    /** Sneaking (roll.skippable): their power right away. */
    @Override
    public void skip() {
        if (phase != Phase.LOCKED && phase != Phase.FALL) lock();
    }

    @Override
    public void run() {
        if (!player.isOnline()) {
            stop();
            manager.finished(player);
            return;
        }
        tick++;
        switch (phase) {
            case FALL -> {
                if (tick % 5 == 1) show(Component.text(COMES[Math.min(COMES.length - 1, tick / 5)], LIGHT), Component.text("A star is falling...", NamedTextColor.GRAY));
                if (tick >= 30) {
                    sound(Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1f, 1f);
                    ring(LIGHT, 2.4);
                    ready();
                }
            }
            case READY -> {
                // (shown again every second, so that it stays)
                if (tick % 20 == 1) star(0);
                if (tick >= (interactive ? 60 : 9)) strike();
            }
            case HIT -> {
                if (tick >= (hits < StarRoll.SHELL ? 7 : 16)) ready();
            }
            case HOLD -> {
                if (tick % 3 == 0) star(1 + tick / 3 % 2);
                if (tick % 5 == 0) sound(Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.8f, 0.6f + tick * 0.02f);
                if (tick >= 16 + 3 * shown.ordinal()) decide();
            }
            case CHOOSE -> chooseTick();
            case LOCKED -> {
                if (tick >= 34) finish();
            }
        }
        if (phase != Phase.LOCKED && tick % 10 == 0) {
            player.sendActionBar(Component.text(interactive ? "Click to break the star" : "The star breaks", LIGHT).append(Component.text(skippable ? "   (sneak to skip)" : "", NamedTextColor.DARK_GRAY)));
        }
    }

    private void enter(Phase to) {
        phase = to;
        tick = 0;
    }

    private void ready() {
        enter(Phase.READY);
        star(0);
    }

    /** The star in the middle of the screen: its shell as long as it has one, and what it is so far. shakes: 1 or 2, a little to one side. */
    private void star(int shakes) {
        int left = Math.max(0, StarRoll.SHELL - hits);
        TextColor c = shown == null ? LIGHT : shown.color();
        Component star = Component.text("◆".repeat(left), ROCK).append(Component.text((shakes == 1 ? " " : "") + (shakes > 0 ? "✦" : "★") + (shakes == 2 ? " " : ""), c).decoration(TextDecoration.BOLD, true)).append(Component.text("◆".repeat(left), ROCK));
        show(star, shown != null ? shown.display() : Component.text(interactive ? "Click to break it!" : "It breaks...", NamedTextColor.GRAY));
    }

    private void strike() {
        hits++;
        sound(Sound.BLOCK_HEAVY_CORE_PLACE, 1f, 0.9f + 0.05f * hits);
        ring(shown == null ? LIGHT : shown.color(), 1.4);
        if (hits < StarRoll.SHELL) {
            enter(Phase.HIT);
            star(1);
        } else if (hits == StarRoll.SHELL) turn(Rarity.COMMON);
        else {
            enter(Phase.HOLD);
            sound(Sound.BLOCK_TRIAL_SPAWNER_ABOUT_TO_SPAWN_ITEM, 1f, 1f);
        }
    }

    /** It breaks, or it becomes rarer. */
    private void decide() {
        if (shown != result.rarity()) {
            turn(Rarity.values()[shown.ordinal() + 1]);
            return;
        }
        enter(Phase.CHOOSE);
        flashes = manager.flashes(result, PACE.length);
        next = 1;
        sound(Sound.BLOCK_VAULT_OPEN_SHUTTER, 1f, 1f);
    }

    private void turn(Rarity r) {
        enter(Phase.HIT);
        shown = r;
        String one = manager.oneIn(r);
        show(Component.text("★ " + r.label().toUpperCase(Locale.ROOT) + " ★", r.color()).decoration(TextDecoration.BOLD, true), Component.text(one, NamedTextColor.GRAY));
        sound(Sound.BLOCK_NOTE_BLOCK_BELL, 0.9f, 0.6f + 0.18f * r.ordinal());
        sound(Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 0.9f, 0.8f);
        ring(r.color(), 1.8 + 0.3 * r.ordinal());
    }

    private void chooseTick() {
        if (tick < next) return;
        flash++;
        if (flash >= flashes.size()) {
            lock();
            return;
        }
        next = tick + PACE[Math.min(flash, PACE.length - 1)];
        Power p = flashes.get(flash);
        show(Component.text("» " + p.displayName() + " «", p.theme().text()).decoration(TextDecoration.BOLD, true), p.rarity().display());
        sound(Sound.BLOCK_TRIPWIRE_CLICK_ON, 0.8f, 0.8f + 0.07f * flash);
    }

    private void lock() {
        enter(Phase.LOCKED);
        player.showTitle(Title.title(Component.text("✦ " + result.displayName() + " ✦", result.theme().text()).decoration(TextDecoration.BOLD, true), result.rarity().display(),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(2500), Duration.ofMillis(300))));
        sound(Sound.BLOCK_ANVIL_LAND, 0.4f, 0.7f);
        sound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1f);
        ring(result.theme().text(), 2.6);
        player.sendActionBar(Component.empty());
    }

    private void show(Component title, Component under) {
        player.showTitle(Title.title(title, under, Title.Times.times(Duration.ZERO, Duration.ofMillis(1500), Duration.ZERO)));
    }

    private void ring(TextColor c, double r) {
        Fx.ring(player.getLocation().add(0, 0.1, 0), Fx.up(), r, 24, hits * 0.4, Color.fromRGB(c.value()), 1.3f);
    }

    private void sound(Sound s, float volume, float pitch) { Sounds.playTo(player, s, volume, Math.max(0.5f, Math.min(2f, pitch))); }

    private void finish() {
        stop();
        cleanup();
        manager.finished(player);
        plugin.powers().setRolling(player, false);
        Reveal.play(plugin, player, result, true);
    }

    @Override
    public void stop() {
        try {
            cancel();
        } catch (IllegalStateException ignored) {
            // it never started
        }
    }

    /** Nothing was put into the world; the line over the hotbar is given back. */
    @Override
    public void cleanup() {
        if (player.isOnline()) player.sendActionBar(Component.empty());
    }
}
