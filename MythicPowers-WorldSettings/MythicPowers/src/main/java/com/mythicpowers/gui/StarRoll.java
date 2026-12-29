package com.mythicpowers.gui;

import com.mythicpowers.MythicPowers;
import com.mythicpowers.fx.Displays;
import com.mythicpowers.fx.Fx;
import com.mythicpowers.fx.LightFont;
import com.mythicpowers.fx.Sounds;
import com.mythicpowers.power.AbilitySpec;
import com.mythicpowers.power.Heads;
import com.mythicpowers.power.Heads.Thing;
import com.mythicpowers.power.Power;
import com.mythicpowers.power.Rarity;
import com.mythicpowers.power.Theme;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.WeatherType;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The Fallen Star (3.0.0): how a player gets a power. A star falls out of the night sky, crashes into the ground in front of them, and they
 * smash it open.
 *
 *  FALL    - the player's own sky turns dark, something glints far away, and it comes right at them. (Where there is no sky it breaks out of the
 *            ground instead.)
 *  RISE    - it lies in its crater, smoking, and floats up.
 *  READY   - a click hits it (roll.interactive; if nobody clicks it breaks by itself).
 *  HIT     - three hits knock its shell of rock off, and a crystal star comes out: Common.
 *  HOLD    - from then on every hit makes the star hold its breath: either it breaks, or it flares up in the next rarity. So the more hits it
 *            survives, the rarer the power, and nobody can tell before the last one. (After Mythic it can go out: DARK, and what comes back is
 *            VoidBorn.)
 *  OPEN    - it bursts. Its rays stand around the light in the middle like a crown...
 *  CHOOSE  - ...and in it the powers of that rarity flash past, slower and slower, until one stays.
 *  REVEAL  - the power: its name slams down, its stars light up, the things its abilities are made of circle it, and its three abilities show.
 *  HOME    - it takes in everything, flies around the player, and stays where their orb floats from now on (Aura).
 *
 * The power was decided (and saved) before any of this starts (RollManager.start): a click only decides when the star is hit, never what is in
 * it. Sneaking skips to the end (roll.skippable). Every part is a display entity, so nothing can hurt anyone, and no block changes.
 */
final class StarRoll extends BukkitRunnable implements RollAnimation {

    private enum Phase { FALL, RISE, READY, HIT, HOLD, DARK, OPEN, CHOOSE, REVEAL, HOME }

    /** A piece of the star: a plate of its shell, or one of its rays. */
    private static final class Piece {
        final ItemDisplay d;
        /** Which way it sticks out of the star, and how it is turned around that. */
        final Vector3f dir;
        final Quaternionf turn;
        /** How long a ray is; which hit knocks a plate off. */
        final float length;
        final int layer;

        Piece(ItemDisplay d, Vector3f dir, float roll, float length, int layer) {
            this.d = d;
            this.dir = dir;
            this.turn = toward(dir).rotateZ(roll);
            this.length = length;
            this.layer = layer;
        }
    }

    /** A shaft of light behind the star, and its angle. */
    private record Shaft(TextDisplay d, float angle) {}

    /** One of the things a power's abilities are made of, on its way around the power. */
    private record Moon(ItemDisplay d, double angle, double far, double high) {}

    private static final double TAU = Math.PI * 2;
    /** How far in front of the player it comes down, at most (closer when a wall is in the way). */
    private static final double MAX_DISTANCE = 4.7;
    /** The first glint, the tick it starts to fall, and how long that takes. */
    private static final int GLINT = 4;
    private static final int FALLS = 20;
    private static final int FLIGHT = 26;
    /** Hits that its shell takes. */
    static final int SHELL = 3;
    /** Nobody clicks: so long it waits at first, and then between two hits. */
    private static final int WAIT_FIRST = 90;
    private static final int WAIT = 60;
    /** How long it holds its breath after a hit, from Common to VoidBorn. */
    private static final int[] BREATH = {15, 17, 20, 24, 28, 30};
    /** Ticks that each power stays while they flash past, and with a skipped roll. */
    private static final int[] FLASHES = {2, 2, 2, 2, 2, 3, 3, 3, 4, 4, 5, 6, 8, 12};
    private static final int[] FEW_FLASHES = {2, 2, 3, 5};
    /** Fireworks of light at the end, and falling glitter, from Common to VoidBorn (roll.fireworks). */
    private static final int[] FIREWORKS = {1, 2, 3, 5, 7, 10};
    private static final int[] GLITTER = {12, 16, 22, 30, 38, 46};

    private static final Color STARLIGHT = Color.fromRGB(0xFFE9AE);
    private static final Color GOLD = Color.fromRGB(0xFFD54A);
    private static final Color NIGHT = Color.fromRGB(0x120A1E);
    private static final TextColor PALE = TextColor.color(0xE8DFFF);
    /** Harmonic minor: the steps of the scale in semitones (note), and a fanfare in it. */
    private static final int[] SCALE = {0, 2, 3, 5, 7, 8, 11};
    private static final int[] FANFARE = {0, 2, 4, 7, 9, 11, 14};
    private static final Thing[] ROCKS = {Thing.STAR_ROCK_A, Thing.STAR_ROCK_B, Thing.STAR_ROCK_C};
    private static final Thing[] RAYS = {Thing.STAR_RAY_COMMON, Thing.STAR_RAY_RARE, Thing.STAR_RAY_EPIC, Thing.STAR_RAY_LEGENDARY, Thing.STAR_RAY_MYTHIC,
            Thing.STAR_RAY_SECRET};
    /** Light in every rarity's colours, and the star's own before anybody knows its rarity. */
    private static final Theme[] LIGHT = new Theme[Rarity.values().length];
    private static final Theme STAR = light(0xFFE9AE, 0xE89A3C, 0xFFFFFF);

    static {
        for (Rarity r : Rarity.values()) {
            int rgb = r.color().value();
            LIGHT[r.ordinal()] = light(rgb, mix(rgb, 0x000000, 0.45), mix(rgb, 0xFFFFFF, 0.6));
        }
    }

    private static Theme light(int primary, int secondary, int accent) {
        return Theme.of(primary, secondary, accent, Material.GLASS, Material.GLASS, "✦✧", Sound.BLOCK_AMETHYST_BLOCK_CHIME, Sound.BLOCK_AMETHYST_BLOCK_CHIME);
    }

    private final MythicPowers plugin;
    private final RollManager manager;
    private final Player player;
    private final Power result;
    /** Their very first power: a welcome. */
    private final boolean first;
    private final Displays dsp;
    private final boolean skippable;
    private final boolean dark;
    private final boolean fireworks;
    private final boolean interactive;

    /** Everything this roll put into the world, so that it is always taken away again. */
    private final List<Display> scene = new ArrayList<>();
    private final List<Piece> rocks = new ArrayList<>();
    private final List<Piece> rays = new ArrayList<>();
    private final List<Shaft> shafts = new ArrayList<>();
    private final List<Moon> moons = new ArrayList<>();
    /** The rim of the crater: pieces of the ground. From Legendary up they float around the star. */
    private final List<ItemDisplay> rim = new ArrayList<>();
    private boolean floating;
    private BossBar bar;
    private TextDisplay banner;
    private TextDisplay prompt;
    private TextDisplay label;
    private TextDisplay odds;
    private ItemDisplay hero;
    private final List<Display> skills = new ArrayList<>();

    private Vector ahead;
    private Vector right;
    private Vector back;
    /** The ground where it lands, the middle of the floating star, and where the star is right now. */
    private Location base;
    private Location mid;
    private Location here;
    /** Where it comes from (null: out of the ground), free height over the scene, and how much smaller everything is in a small room. */
    private Location from;
    private double open;
    private double ceiling;
    /** What is out of the way in the player's own game (roll.clear-view), or null. */
    private Clearing clearing;
    private boolean blown;
    private int since;
    private double zoom = 1;

    private Phase phase = Phase.FALL;
    private int tick;
    private int age;
    /** Goes up when the roll jumps ahead: what was planned before it doesn't happen anymore. */
    private int epoch;
    private boolean skipped;
    private boolean stormy;
    private boolean done;
    /** Hits so far, how long the current phase lasts, how long the star has waited, and a click that came too early. */
    private int hits;
    private int until;
    private int waited;
    /** How many hits in a row it broke by itself. */
    private int alone;
    private boolean eager;
    /** The rarity that the star shows (null: still in its shell), how big its rays are, how it is turned, and how fast it turns. */
    private Rarity shown;
    private double size;
    private double angle;
    private double speed = 0.05;
    /** CHOOSE: the powers that flash past, how long each stays, which one it is, and when the next one comes. */
    private final List<Power> flashes = new ArrayList<>();
    private int[] pace = FLASHES;
    private int flash;
    private int nextFlash;

    StarRoll(MythicPowers plugin, RollManager manager, Player player, Power result, boolean first) {
        this.plugin = plugin;
        this.manager = manager;
        this.player = player;
        this.result = result;
        this.first = first;
        this.dsp = plugin.displays();
        this.skippable = plugin.getConfig().getBoolean("roll.skippable", true);
        this.dark = plugin.getConfig().getBoolean("roll.dramatic-sky", true);
        this.fireworks = plugin.getConfig().getBoolean("roll.fireworks", true);
        this.interactive = plugin.getConfig().getBoolean("roll.interactive", true);
    }

    @Override
    public Player player() { return player; }

    // =====================================================================================
    //                                       THE PLACE
    // =====================================================================================

    @Override
    public void begin() {
        Location stand = player.getLocation();
        stand.setYaw(bestYaw());
        double rad = Math.toRadians(stand.getYaw());
        ahead = new Vector(-Math.sin(rad), 0, Math.cos(rad));
        back = ahead.clone().multiply(-1);
        right = new Vector(-ahead.getZ(), 0, ahead.getX());
        // (3.1.0: with roll.clear-view what stands in the way goes when it hits the ground, so there is always room for it)
        boolean clear = plugin.getConfig().getBoolean("roll.clear-view", true);
        double distance = clear ? MAX_DISTANCE : clamp(open - 1.7, 2.8, MAX_DISTANCE);
        Location spot = stand.clone().add(ahead.clone().multiply(distance));
        spot.setYaw(0f);
        spot.setPitch(0f);
        double roof = headroom(spot);
        if (clear) clearing = new Clearing(player, stand, ahead, right, distance);
        boolean buried = clear && !(spot.getBlock().isPassable() && spot.clone().add(0, 1, 0).getBlock().isPassable());
        if (buried) spot.setY(clearing.floor);
        ceiling = clear ? Clearing.HIGH : roof;
        // (3.1.0: closer and bigger than it was, because with a high field of view everything in the world looks small; roll.size)
        double size = clamp(plugin.getConfig().getDouble("roll.size", 1.3), 0.6, 1.6);
        zoom = clamp(Math.min(size * distance / MAX_DISTANCE, ceiling / 4.5), 0.5, size);
        mid = spot.clone().add(0, clamp(2.3 * zoom, 1.25, ceiling - 0.9), 0);
        base = buried ? spot.clone() : ground(spot);
        from = buried || roof < 7 ? null : sky();
        stand.setPitch((float) clamp(-Math.toDegrees(Math.atan2(mid.getY() - stand.getY() - 1.75, distance)), -30, 10));
        player.teleport(stand);

        bar = BossBar.bossBar(Component.text(from == null ? "Something moves in the ground..." : "A star is falling...", PALE), 0f, BossBar.Color.WHITE, BossBar.Overlay.PROGRESS);
        player.showBossBar(bar);
        player.showTitle(Title.title(
                Component.text(from == null ? "✦ SOMETHING IS COMING ✦" : first ? "✦ A STAR IS FALLING ✦" : "✦ ANOTHER STAR FALLS ✦", PALE).decoration(TextDecoration.BOLD, true),
                Component.text(first ? "Your power is inside. Break it open." : "A new power is inside. Break it open.", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(250), Duration.ofMillis(1300), Duration.ofMillis(400))));
        if (dark) plugin.engine().night(player, 20 * 120);
        sound(Sound.BLOCK_BEACON_DEACTIVATE, 0.7f, 0.6f);
        runTaskTimer(plugin, 1L, 1L);
    }

    /** Which way to look so that there is room in front of the player: the way they look already, if possible. */
    private float bestYaw() {
        float look = player.getLocation().getYaw(), best = look;
        Location eye = player.getEyeLocation();
        double most = -1;
        for (int i = 0; i < 8; i++) {
            float yaw = look + (i + 1) / 2 * 45f * (i % 2 == 1 ? 1 : -1);
            double rad = Math.toRadians(yaw);
            Vector way = new Vector(-Math.sin(rad), 0, Math.cos(rad));
            double free = Math.min(clear(eye, way, 8), clear(eye.clone().add(0, -1, 0), way, 8));
            if (free > most + 0.01) {
                most = free;
                best = yaw;
            }
            if (free >= 7.4) break;
        }
        open = Math.max(0, most);
        return best;
    }

    /** How far it is to the next wall. */
    private static double clear(Location at, Vector way, double most) {
        RayTraceResult r = at.getWorld().rayTraceBlocks(at, way, most, FluidCollisionMode.NEVER, true);
        return r == null ? most : r.getHitPosition().distance(at.toVector());
    }

    private static double headroom(Location at) { return 1 + clear(at.clone().add(0, 1, 0), new Vector(0, 1, 0), 7); }

    /** The ground there: a little higher or lower than the player stands, or as high as they stand if there is none. */
    private static Location ground(Location at) {
        RayTraceResult r = at.getWorld().rayTraceBlocks(at.clone().add(0, 1.2, 0), new Vector(0, -1, 0), 5.2, FluidCollisionMode.ALWAYS, true);
        Location l = at.clone();
        if (r != null) l.setY(r.getHitPosition().getY());
        return l;
    }

    /** Where in the sky the star comes from: far away in front of the player, a little to one side, wherever nothing is in its way. Null: nowhere. */
    private Location sky() {
        if (base.getWorld().getEnvironment() == World.Environment.NETHER) return null;
        double aside = ThreadLocalRandom.current().nextBoolean() ? 1 : -1;
        // (no further away than their game shows anything: some play with a render distance of 2 or 4 chunks)
        double near = clamp((player.getClientViewDistance() * 16 - 14) / 62.0, 0.3, 1);
        for (double[] way : new double[][]{{46, 27, 15}, {46, 27, -15}, {34, 30, 10}, {34, 30, -10}, {18, 36, 6}, {6, 40, 3}}) {
            Location far = base.clone().add(ahead.clone().multiply(way[0] * near)).add(right.clone().multiply(way[2] * aside * near)).add(0, Math.max(14, way[1] * near), 0);
            Location low = base.clone().add(0, 1, 0);
            Vector up = far.toVector().subtract(low.toVector());
            if (clear(low, up.clone().normalize(), up.length()) >= up.length() - 0.1) return far;
        }
        return null;
    }

    // =====================================================================================
    //                                       THE CLOCK
    // =====================================================================================

    @Override
    public void run() {
        if (!player.isOnline()) {
            stop();
            cleanup();
            manager.finished(player);
            return;
        }
        advance();
        // (whatever the server sent again in the meantime, because of a click or somebody who builds there)
        if (blown && !done && ++since % 20 == 0) clearing.open();
    }

    private void advance() {
        // somebody (or something) took them away from here: they get their power where they are now
        if (away()) {
            finish();
            return;
        }
        age++;
        tick++;
        switch (phase) {
            case FALL -> fallTick();
            case RISE -> riseTick();
            case READY -> readyTick();
            case HIT -> {
                idle();
                if (tick >= until) ready();
            }
            case HOLD -> holdTick();
            case DARK -> darkTick();
            case OPEN -> {
                if (tick >= 4) gather(4, 1.9);
                if (tick >= until) choose();
            }
            case CHOOSE -> chooseTick();
            case REVEAL -> revealTick();
            case HOME -> homeTick();
        }
        if (skippable && phase.ordinal() < Phase.OPEN.ordinal() && age % 20 == 5) {
            player.sendActionBar(Component.text("Sneak to skip", NamedTextColor.DARK_GRAY));
        }
        // stars go on falling, far away
        if (from != null && phase.ordinal() < Phase.HOME.ordinal() && age > 60 && age % 34 == 0) farStar();
    }

    /** They aren't where the star is anymore: they went through a portal, or somebody teleported them. */
    private boolean away() {
        Location now = player.getLocation();
        return now.getWorld() != base.getWorld() || now.distanceSquared(base) > 24 * 24;
    }

    private void enter(Phase next, int lasts) {
        phase = next;
        tick = 0;
        until = lasts;
    }

    /** A click (roll.interactive). One that comes while the star still shakes counts as soon as it can. */
    @Override
    public void press() {
        if (!interactive || done || away()) return;
        if (phase == Phase.READY) strike();
        else if (phase == Phase.HIT && tick >= 3) eager = true;
    }

    /** The player sneaked: right to the moment when it breaks. */
    @Override
    public void skip() {
        if (done || skipped || phase.ordinal() >= Phase.REVEAL.ordinal() || away()) return;
        skipped = true;
        epoch++;
        // (before it has hit the ground, too)
        if (!blown) clear();
        if (phase == Phase.CHOOSE) {
            lock();
            return;
        }
        gone(prompt, 3);
        prompt = null;
        if (here == null) here = mid.clone();
        for (Piece p : new ArrayList<>(rocks)) loose(p, 1.2);
        glide(mid, 3);
        if (shown != result.rarity()) dress(result.rarity(), false);
        burstOpen();
    }

    // =====================================================================================
    //                                       IT FALLS
    // =====================================================================================

    private void fallTick() {
        if (from == null) {
            tremble();
            return;
        }
        // far away in the sky, something glints
        if (tick == GLINT || tick == GLINT + 7 || tick == GLINT + 13) {
            int n = tick == GLINT ? 0 : tick == GLINT + 7 ? 1 : 2;
            if (n == 0) corona();
            blaze(7 + 3 * n, 0.3 + 0.12 * n, 3, 1);
            blaze(3.5, 0.2, 3, 4);
            sound(Sound.BLOCK_BELL_RESONATE, 0.35f + 0.15f * n, 1.2f + 0.2f * n);
        }
        if (tick == FALLS - 2) build(from, 1.35);
        if (tick == FALLS) {
            here = base.clone().add(0, 0.55 * zoom, 0);
            for (Piece p : rocks) dsp.glide(p.d, here, FLIGHT, 1);
            for (TextDisplay d : corona) dsp.glide(d, here, FLIGHT, 1);
            blaze(5.5, 0.5, 5, 1);
            tail();
            sound(Sound.ITEM_TRIDENT_RIPTIDE_3, 1f, 1f);
        }
        int k = tick - FALLS;
        if (k > 1 && k <= FLIGHT) {
            // it burns: a trail stays behind it
            double u = Math.min(1, k / (double) FLIGHT), before = Math.max(0, (k - 1) / (double) FLIGHT);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            for (int i = 0; i < 3; i++) {
                Location at = between(from, here, before + (u - before) * i / 3);
                float big = (float) (0.55 + 0.9 * (1 - u));
                dsp.sprite(at.add(r.nextDouble(-0.5, 0.5), r.nextDouble(-0.4, 0.6), r.nextDouble(-0.5, 0.5)), i == 0 ? Color.WHITE : i == 1 ? STARLIGHT : Color.fromRGB(0xE89A3C), 235, big, 11 + r.nextInt(6));
            }
            if (k % 2 == 0) {
                angle += 0.5;
                pose(2);
            }
            // (it flickers, and it isn't in its own way when it is close)
            if (k % 3 == 0 && k > 5) blaze(k > FLIGHT - 7 ? 2.6 : 4.4 + r.nextDouble(1.6), k > FLIGHT - 12 ? 0.2 : 0.4, 3, 0);
        }
        if (k == FLIGHT + 1) crash();
    }

    /** What shines around it while it falls: long points of light, like a star has them. */
    private final List<TextDisplay> corona = new ArrayList<>();

    private void corona() {
        for (int i = 0; i < 8; i++) {
            TextDisplay d = own(dsp.light(from, LightFont.Pic.RAY, i % 2 == 0 ? Color.WHITE : STARLIGHT, 235, shaftTf(0, 0.01f, 0.01f), Display.Billboard.CENTER, 0));
            if (d == null) continue;
            // (seen from far away)
            d.setViewRange(4f);
            corona.add(d);
        }
    }

    /** The points get so long and so wide: up, down and to the sides twice as long as between them. */
    private void blaze(double length, double wide, int ticks, int delay) {
        for (int i = 0; i < corona.size(); i++) {
            boolean big = i % 2 == 0;
            dsp.animate(corona.get(i), shaftTf((float) (i * TAU / 8), (float) (wide * (big ? 1 : 0.7)), (float) (length * (big ? 1 : 0.45))), ticks, delay);
        }
    }

    /** Its tail: beams of light that point back to where it came from. */
    private void tail() {
        Vector way = from.toVector().subtract(here.toVector());
        Vector3f d = way.toVector3f().normalize();
        Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), d);
        for (int i = 0; i < 4; i++) {
            float wide = i < 2 ? 1.1f : 0.45f, length = i < 2 ? 13f : 8f;
            TextDisplay t = own(dsp.light(from, LightFont.Pic.RAY, i < 2 ? Color.fromRGB(0xE89A3C) : STARLIGHT, i < 2 ? 150 : 225,
                    Displays.quadTf(new Quaternionf(q).rotateY(i * 1.5708f), wide, length, new Vector3f(d).mul(length / 2f)), Display.Billboard.FIXED, 0));
            if (t == null) continue;
            dsp.glide(t, here, FLIGHT, 1);
            after(FLIGHT + 1, () -> dsp.remove(t));
        }
    }

    /** No sky: the ground trembles, it cracks, and then the star breaks out of it. */
    private void tremble() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (tick % 6 == 1) {
            debris(base, 2 + tick / 12, 0.35 + tick * 0.008);
            sound(Sound.BLOCK_SCULK_SHRIEKER_SHRIEK, 0.12f + tick * 0.004f, 0.5f);
            sound(Sound.ENTITY_WARDEN_HEARTBEAT, 0.6f + tick * 0.01f, 0.7f + tick * 0.008f);
        }
        if (tick == 8 || tick == 22) dsp.cracks(base.clone().add(0, 0.05, 0), STAR, (float) ((tick == 8 ? 1.6 : 2.8) * zoom), 60);
        if (tick % 3 == 0) {
            Location l = base.clone().add(r.nextDouble(-1, 1) * zoom, 0.1, r.nextDouble(-1, 1) * zoom);
            dsp.spark(l, l.clone().add(0, 0.8 + tick * 0.02, 0), STARLIGHT, 230, 0.16f, 9);
        }
        if (tick == 36) {
            here = base.clone().add(0, 0.55 * zoom, 0);
            build(base.clone().add(0, -1.4 * zoom, 0), 1);
            for (Piece p : rocks) dsp.glide(p.d, here, 4, 1);
        }
        if (tick == 40) crash();
    }

    /** The star in its shell: twelve plates of rock, like the sides of a die with twelve sides. */
    private void build(Location at, double scale) {
        double g = (1 + Math.sqrt(5)) / 2;
        List<Vector3f> ways = new ArrayList<>();
        for (int a = -1; a <= 1; a += 2) for (int b = -1; b <= 1; b += 2) {
            ways.add(new Vector3f(0, a, (float) (b * g)));
            ways.add(new Vector3f(a, (float) (b * g), 0));
            ways.add(new Vector3f((float) (b * g), 0, a));
        }
        Collections.shuffle(ways);
        // what the player looks at breaks off first
        Vector3f eye = back.toVector3f();
        ways.sort((a, b) -> Float.compare(b.dot(eye), a.dot(eye)));
        ThreadLocalRandom r = ThreadLocalRandom.current();
        size = 0;
        rocky = scale;
        for (int i = 0; i < ways.size(); i++) {
            Vector3f dir = ways.get(i).normalize();
            ItemDisplay d = own(dsp.thing(at, ROCKS[i % ROCKS.length], Color.fromRGB(0x4A4558), tiny()));
            if (d == null) continue;
            // (front and back take turns, so that the shell opens on all sides)
            rocks.add(new Piece(d, dir, r.nextFloat() * 6.28f, 0, (i * 5) % ways.size() % SHELL));
        }
        for (Piece p : rocks) dsp.animate(p.d, rockTf(p, spin(), 0, 0, 0), 3, 1);
    }

    /** How big the plates of the shell are (bigger while it is far away). */
    private double rocky = 1;

    /** It hits the ground. */
    private void crash() {
        enter(Phase.RISE, 34);
        for (TextDisplay d : corona) {
            dsp.animate(d, shaftTf(0, 0.01f, 0.01f), 4, 0);
            dsp.until(d, 6);
        }
        corona.clear();
        for (Piece p : rocks) p.d.setTeleportDuration(1);
        rocky = 1;
        pose(3);
        Location low = base.clone().add(0, 0.3, 0);
        dsp.flash(low, Color.WHITE, 9f, 8);
        dsp.flash(low.clone().add(0, 0.6, 0), STARLIGHT, 6f, 12);
        dsp.blast(low, STAR, 3.4f, 14);
        dsp.shockwave(low, STAR, 0.5, 6.5, 30, 11, 0.4f);
        dsp.shockwave(low, STAR, 0.3, 3.6, 20, 15, 0.26f);
        dsp.cracks(base.clone().add(0, 0.06, 0), STAR, (float) (4.4 * zoom), 150);
        dsp.burst(low, STAR, 26, 3.4, 15);
        Fx.expandingRing(plugin, base.clone().add(0, 0.1, 0), 5.5, 12, STARLIGHT, Color.WHITE);
        clear();
        debris(base, 14, 1);
        crater();
        for (int i = 0; i < 7; i++) {
            double a = i * TAU / 7;
            dsp.smoke(base.clone().add(Math.cos(a) * 1.1 * zoom, 0.4, Math.sin(a) * 1.1 * zoom), Color.fromRGB(0x4A4456), 2.2f, 34 + i * 3);
        }
        shake();
        loud(Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.4f, 1f);
        loud(Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 0.6f);
        bar.name(Component.text("The Fallen Star", PALE).decoration(TextDecoration.BOLD, true));
    }

    /** The rim of its crater: pieces of whatever the ground is made of, pushed up all around. */
    private void crater() {
        ItemStack what = new ItemStack(earth());
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int n = 11;
        for (int i = 0; i < n; i++) {
            double a = i * TAU / n + r.nextDouble(0.3), far = (1.25 + r.nextDouble(0.25)) * zoom;
            Vector out = new Vector(Math.cos(a), 0, Math.sin(a));
            ItemDisplay d = own(dsp.item(base.clone().add(out.clone().multiply(far)).add(0, 0.02, 0), what, tiny(), 0));
            if (d == null) continue;
            float big = (float) ((0.75 + r.nextDouble(0.55)) * zoom);
            dsp.animate(d, new Transformation(new Vector3f(), new Quaternionf().rotationY((float) Math.atan2(out.getX(), out.getZ())).rotateX(0.6f + r.nextFloat() * 0.5f).rotateZ(r.nextFloat() * 0.8f - 0.4f),
                    new Vector3f(big, big * 0.8f, big), new Quaternionf()), 3, 1);
            rim.add(d);
        }
    }

    /** What the ground is made of there (something that can be shown as an item). */
    private Material earth() {
        Material m = base.clone().add(0, -0.4, 0).getBlock().getType();
        return m != null && m.isItem() && m.isSolid() && m.isBlock() ? m : Material.COBBLED_DEEPSLATE;
    }

    /** Pieces of the ground fly up and come down again. */
    /** The blast takes along everything that stands between them and their star (see Clearing). */
    private void clear() {
        if (clearing == null || clearing.empty()) return;
        List<Block> solid = new ArrayList<>(clearing.solid());
        clearing.open();
        blown = true;
        Collections.shuffle(solid);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (Block b : solid.subList(0, Math.min(16, solid.size()))) {
            Location l = b.getLocation().add(0.5, 0.5, 0.5);
            ItemDisplay d = own(dsp.item(l, new ItemStack(b.getType()), new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.9f), new Quaternionf()), 26));
            if (d == null) continue;
            Vector away = l.toVector().subtract(base.toVector()).setY(0);
            if (away.lengthSquared() < 0.01) away = ahead.clone();
            away.normalize().multiply(3 + r.nextDouble(3));
            Quaternionf q = new Quaternionf().rotationXYZ(r.nextFloat() * 4, r.nextFloat() * 4, r.nextFloat() * 4);
            dsp.animate(d, new Transformation(new Vector3f((float) away.getX(), 1.6f + r.nextFloat() * 2.4f, (float) away.getZ()), q, new Vector3f(0.05f), new Quaternionf()), 18, 1);
        }
    }

    private void debris(Location at, int n, double hard) {
        ItemStack what = new ItemStack(earth());
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < n; i++) {
            double a = r.nextDouble(TAU), far = (0.8 + r.nextDouble(1.9)) * hard * zoom, high = (0.9 + r.nextDouble(1.9)) * hard;
            float big = (float) (0.22 + r.nextDouble(0.36));
            ItemDisplay d = own(dsp.item(at.clone().add(0, 0.2, 0), what, new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(big), new Quaternionf()), 34));
            if (d == null) continue;
            Vector3f top = new Vector3f((float) (Math.cos(a) * far), (float) high, (float) (Math.sin(a) * far)), low = new Vector3f(top).mul(1.8f, 0, 1.8f);
            Quaternionf q = new Quaternionf().rotationXYZ(r.nextFloat() * 3, r.nextFloat() * 3, r.nextFloat() * 3), q2 = new Quaternionf(q).rotateXYZ(1.6f, 1.1f, 0.7f);
            int up = 5 + (int) (high * 1.5);
            dsp.animate(d, new Transformation(top, q, new Vector3f(big), new Quaternionf()), up, 1);
            dsp.animate(d, new Transformation(low, q2, new Vector3f(big), new Quaternionf()), up + 1, 1 + up);
            dsp.animate(d, new Transformation(low, q2, new Vector3f(0.01f), new Quaternionf()), 6, 26);
        }
    }

    private void riseTick() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        // it glows and smokes in its crater, and then it floats up
        if (tick < 14 && tick % 3 == 0) dsp.smoke(here.clone().add(r.nextDouble(-0.6, 0.6), 0.6, r.nextDouble(-0.6, 0.6)), Color.fromRGB(0x5A5468), 1.3f, 26);
        if (tick == 12) sound(Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 0.7f);
        if (tick == 14) glide(mid, 16);
        if (tick >= 14 && tick % 2 == 0) {
            Location l = here.clone().add(r.nextDouble(-0.7, 0.7), -0.7 * zoom, r.nextDouble(-0.7, 0.7));
            dsp.spark(l, new Location(l.getWorld(), l.getX(), base.getY(), l.getZ()), r.nextBoolean() ? STARLIGHT : Color.fromRGB(0x5A5468), 220, 0.13f, 8);
        }
        idle();
        if (tick >= until) ready();
    }

    // =====================================================================================
    //                                       THE HITS
    // =====================================================================================

    private void ready() {
        enter(Phase.READY, 0);
        waited = 0;
        if (interactive && prompt == null) {
            prompt = own(dsp.text(mid.clone().add(0, -1.72 * zoom, 0).add(back.clone().multiply(0.9)), Component.text("▶ ", GOLD_TEXT).append(Component.text("CLICK TO BREAK IT", NamedTextColor.WHITE)
                    .decoration(TextDecoration.BOLD, true)).append(Component.text(" ◀", GOLD_TEXT)), 0.01f, Display.Billboard.CENTER, 0));
        }
        if (prompt != null) dsp.animate(prompt, scaleTf(1.15 * zoom), 4, 1);
        if (eager) {
            eager = false;
            after(2, () -> {
                if (phase == Phase.READY) strike();
            });
        }
    }

    private static final TextColor GOLD_TEXT = TextColor.color(0xFFD54A);

    private void readyTick() {
        idle();
        waited++;
        if (prompt != null && waited % 16 == 8) dsp.animate(prompt, scaleTf(1.28 * zoom), 7, 0);
        if (prompt != null && waited % 16 == 0) dsp.animate(prompt, scaleTf(1.1 * zoom), 7, 0);
        if (waited < (interactive ? hits == 0 ? WAIT_FIRST : alone > 1 ? WAIT / 3 : WAIT : hits == 0 ? 12 : 7)) return;
        // (nobody clicks: from the third time on it doesn't wait that long anymore)
        int before = alone;
        strike();
        alone = before + 1;
    }

    /** What the star does while nothing happens: it turns, breathes, drips sparks, and its heart beats faster the rarer it is. */
    private void idle() {
        int rank = shown == null ? -1 : shown.ordinal();
        if (age % 4 == 0) {
            angle += speed * 4;
            pose(4);
            if (floating) orbitRim(4);
        }
        if (phase == Phase.READY && tick % 12 == 1) glide(mid.clone().add(0, tick % 24 == 1 ? 0.07 : -0.05, 0), 12);
        if (age % 22 == 0) turnShafts(22);
        if (age % 3 == 0) {
            Theme t = rank < 0 ? STAR : LIGHT[rank];
            ThreadLocalRandom r = ThreadLocalRandom.current();
            Location l = here.clone().add(sphere(r, 1.25 * zoom));
            dsp.sprite(l, r.nextInt(3) == 0 ? Color.WHITE : t.primary(), 230, 0.13f + 0.02f * Math.max(0, rank), 14);
        }
        int beat = rank < 1 ? 0 : 34 - 4 * rank;
        if (beat > 0 && age % beat == 0) sound(Sound.ENTITY_WARDEN_HEARTBEAT, 0.45f + 0.08f * rank, 0.8f + 0.06f * rank);
        if (age % 50 == 0) sound(Sound.BLOCK_BEACON_AMBIENT, 0.5f, 0.6f + 0.12f * Math.max(0, rank));
    }

    /** The player hits the star. */
    private void strike() {
        hits++;
        waited = 0;
        alone = 0;
        player.swingMainHand();
        if (prompt != null) dsp.animate(prompt, scaleTf(0.01), 3, 0);
        int rank = shown == null ? 0 : shown.ordinal();
        Theme t = shown == null ? STAR : LIGHT[rank];
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location touch = here.clone().add(back.clone().multiply(1.1 * zoom)).add(right.clone().multiply(r.nextDouble(-0.35, 0.35))).add(0, r.nextDouble(-0.3, 0.35), 0);
        dsp.hitStar(touch, t);
        dsp.flash(touch, Color.WHITE, 2.6f + 0.3f * rank, 5);
        for (int i = 0; i < 12 + 2 * rank; i++) {
            Vector out = sphere(r, 1.5 + r.nextDouble(1.4)).add(back.clone().multiply(0.9));
            dsp.spark(touch, touch.clone().add(out), i % 3 == 0 ? Color.WHITE : i % 3 == 1 ? t.primary() : t.accent(), 240, 0.13f + r.nextFloat() * 0.1f, 8 + r.nextInt(6));
        }
        loud(Sound.BLOCK_HEAVY_CORE_PLACE, 1f, 0.9f + 0.05f * hits);
        recoil(0.32 + 0.03 * rank);
        if (hits <= SHELL) {
            crack(hits);
            return;
        }
        // now it holds its breath: does it break?
        enter(Phase.HOLD, BREATH[rank]);
        sound(Sound.BLOCK_TRIAL_SPAWNER_ABOUT_TO_SPAWN_ITEM, 1f, 19f / BREATH[rank]);
    }

    /** The star is knocked back and swings home. */
    private void recoil(double far) {
        glide(mid.clone().add(ahead.clone().multiply(far)).add(0, 0.05, 0), 2);
        after(3, () -> glide(mid.clone().add(back.clone().multiply(far * 0.35)), 4));
        after(7, () -> glide(mid, 5));
    }

    /** One of the first three hits: a third of the shell flies off, and the light inside gets out. */
    private void crack(int n) {
        int layer = n - 1;
        for (Piece p : new ArrayList<>(rocks)) if (p.layer == layer || n == SHELL) loose(p, 1);
        dsp.smoke(here, Color.fromRGB(0x4A4456), 1.6f, 16);
        sound(Sound.ENTITY_WITHER_BREAK_BLOCK, 0.35f, 0.9f + 0.15f * n);
        if (rays.isEmpty()) sprout(Rarity.COMMON);
        size = n == SHELL ? 1 : 0.4 + 0.13 * n;
        pose(4);
        bar.progress(n / (float) (SHELL + 1));
        if (n < SHELL) {
            enter(Phase.HIT, 9);
            return;
        }
        // the crystal is bare
        enter(Phase.HIT, 16);
        dress(Rarity.COMMON, true);
    }

    /** A plate of the shell breaks off, flies away and lies on the ground for a moment. */
    private void loose(Piece p, double hard) {
        rocks.remove(p);
        if (!p.d.isValid()) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Vector3f out = spin().transform(new Vector3f(p.dir)), t = new Vector3f(p.d.getTransformation().getTranslation());
        Quaternionf q = new Quaternionf(p.d.getTransformation().getLeftRotation());
        float s = (float) (ROCK * zoom), low = (float) (base.getY() - here.getY() + 0.12);
        Vector3f way = new Vector3f(out).mul((float) ((1.0 + r.nextDouble(0.7)) * hard)).add(0, 0.55f, 0), one = new Vector3f(t).add(way);
        Vector3f to = back.toVector3f();
        float close = way.dot(to);
        if (close > 0.5f) {
            way.sub(new Vector3f(to).mul(close - 0.5f));
            one.set(t).add(way);
        }
        Vector3f two = new Vector3f(t).add(new Vector3f(way.x, 0, way.z).mul(1.9f));
        two.y = low;
        Quaternionf q1 = new Quaternionf(q).rotateXYZ(r.nextFloat() * 2 - 1, r.nextFloat() * 2 - 1, r.nextFloat() * 2 - 1), q2 = new Quaternionf(q1).rotateXYZ(r.nextFloat() * 3 - 1.5f, r.nextFloat() * 2, 0.6f);
        dsp.animate(p.d, new Transformation(one, q1, new Vector3f(s), new Quaternionf()), 5, 0);
        dsp.animate(p.d, new Transformation(two, q2, new Vector3f(s), new Quaternionf()), 7, 5);
        dsp.animate(p.d, new Transformation(two, q2, new Vector3f(0.01f), new Quaternionf()), 8, 24);
        dsp.until(p.d, 33);
        dsp.spark(here, here.clone().add(new Vector(one.x, one.y, one.z)), STARLIGHT, 235, 0.2f, 7);
    }

    /** It holds its breath: it draws all light into itself, gets smaller and shakes, more and more. */
    private void holdTick() {
        double u = tick / (double) until;
        int rank = shown.ordinal();
        if (tick == 7) gone(banner, 5);
        if (floating && tick % 4 == 0) orbitRim(4);
        if (tick % 2 == 0) {
            angle += 0.1 + 0.55 * u;
            size = height(rank) * (1 - 0.42 * u);
            shiver = 0.015 + 0.055 * u;
            pose(2);
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < 2; i++) {
            Location far = here.clone().add(sphere(r, (2.6 - 0.9 * u) * zoom));
            dsp.spark(far, here, i == 0 ? Color.WHITE : LIGHT[rank].primary(), 235, 0.16f, 6);
        }
        if (tick % Math.max(3, 8 - (int) (6 * u)) == 0) sound(Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.5f + 0.5f * (float) u, 0.6f + 0.5f * (float) u);
        if (tick < until) return;
        shiver = 0;
        // (the one moment that counts: until now nothing told the two apart)
        if (shown == result.rarity()) burstOpen();
        else if (shown == Rarity.MYTHIC) goDark();
        else {
            Rarity next = Rarity.values()[rank + 1];
            dress(next, true);
            enter(Phase.HIT, 14 + 3 * next.ordinal());
        }
    }

    private double shiver;

    /** How far its rays reach in every rarity. */
    private static double height(int rank) { return 1 + 0.07 * rank; }

    /** Its fourteen rays: six long ones, and a shorter one in every corner between them. */
    private void sprout(Rarity r) {
        List<Vector3f> ways = new ArrayList<>();
        for (int s = -1; s <= 1; s += 2) {
            ways.add(new Vector3f(s, 0, 0));
            ways.add(new Vector3f(0, s, 0));
            ways.add(new Vector3f(0, 0, s));
        }
        for (int x = -1; x <= 1; x += 2) for (int y = -1; y <= 1; y += 2) for (int z = -1; z <= 1; z += 2) ways.add(new Vector3f(x, y, z).normalize());
        for (int i = 0; i < ways.size(); i++) {
            ItemDisplay d = own(dsp.thing(here, RAYS[r.ordinal()], rarityColor(r), tiny()));
            if (d != null) rays.add(new Piece(d, ways.get(i), 0, i < 6 ? 1.28f : 0.82f, 0));
        }
    }

    /** The star shows this rarity from now on. loud: with everything that belongs to it. */
    private void dress(Rarity r, boolean loud) {
        shown = r;
        int rank = r.ordinal();
        if (rays.isEmpty()) sprout(r);
        ItemStack what = Heads.of(RAYS[rank], r.color().value());
        for (Piece p : rays) if (p.d.isValid()) p.d.setItemStack(what);
        size = height(rank);
        speed = 0.05 + 0.014 * rank;
        // it shoots out too far, and swings back
        double full = size;
        size = full * 1.35;
        angle += 0.5;
        pose(3);
        size = full;
        after(4, () -> pose(5));
        shine(LIGHT[rank], 4 + 2 * rank);
        bar.color(barColor(r));
        bar.progress(Math.min(1f, (SHELL + rank + 1) / (float) (SHELL + Rarity.values().length)));
        String one = manager.oneIn(r);
        bar.name(Component.text("★".repeat(r.stars()) + " " + r.label().toUpperCase(Locale.ROOT), r.color()).decoration(TextDecoration.BOLD, true)
                .append(Component.text(one.isEmpty() ? "" : "   " + one, NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)));
        if (!loud) return;

        Theme t = LIGHT[rank];
        slam(Component.text(r.label().toUpperCase(Locale.ROOT) + (rank == 0 ? "" : "!".repeat(Math.min(3, (rank + 1) / 2))), clear(r)).decoration(TextDecoration.BOLD, true), 1.35 + 0.12 * rank);
        dsp.flash(here, Color.WHITE, 3.5f + 0.7f * rank, 7);
        dsp.flash(here, t.primary(), 5f + rank, 11);
        dsp.burst(here, t, 14 + 6 * rank, 2.2 + 0.3 * rank, 13);
        dsp.pulse(here, t.primary(), 1f, (float) ((14 + 5 * rank) * zoom), 230, 9, 1, 12);
        Fx.expandingRing(plugin, base.clone().add(0, 0.1, 0), 3 + 0.8 * rank, 12, t.primary(), Color.WHITE);
        dsp.cracks(base.clone().add(0, 0.07, 0), t, (float) ((3 + 0.5 * rank) * zoom), 90);
        sound(Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 0.9f, 0.7f + 0.08f * rank);
        chord(Sound.BLOCK_NOTE_BLOCK_BELL, 0.6f + 0.07f * rank, rank);
        if (rank >= 1) shake();
        if (rank >= 2) sound(Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.5f, 0.8f);
        if (rank >= 3) {
            nearby(r);
            pillar(t, rank);
            sound(Sound.BLOCK_END_PORTAL_SPAWN, 0.6f, 1.1f - 0.1f * (rank - 3));
            lift();
            shower(t);
        }
        if (r == Rarity.MYTHIC) {
            sound(Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 0.9f);
            for (int i = 0; i < 5; i++) {
                double a = i * TAU / 5 + 0.3;
                Location g = base.clone().add(Math.cos(a) * 3.2 * zoom, 0, Math.sin(a) * 3.2 * zoom);
                after(1 + i * 2, () -> {
                    dsp.strike(g, t.primary(), Color.WHITE, 0.4f, 16, 10);
                    sound(Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.6f, 1.1f);
                });
            }
        }
    }

    // ------------------------------------------------------------------ VoidBorn

    /** After Mythic nothing should be left. The star goes out, and so does everything else. */
    private void goDark() {
        enter(Phase.DARK, 58);
        size = 0.01;
        pose(3);
        clearShafts(3);
        gone(banner, 3);
        banner = null;
        bar.name(Component.text("...", NamedTextColor.DARK_GRAY));
        bar.color(BossBar.Color.WHITE);
        bar.progress(0f);
        dsp.flash(here, NIGHT, 4f, 6);
        sound(Sound.BLOCK_CONDUIT_DEACTIVATE, 1f, 0.5f);
        if (dark) {
            player.setPlayerWeather(WeatherType.DOWNFALL);
            stormy = true;
        }
    }

    private void darkTick() {
        // nothing. A heartbeat. Nothing. And then something looks back
        if (tick == 16 || tick == 28 || tick == 38) sound(Sound.ENTITY_WARDEN_HEARTBEAT, 0.8f + tick * 0.01f, 0.55f + tick * 0.004f);
        if (tick == 24) dsp.voidHole(here, result.theme(), (float) (2.6 * zoom), 40);
        if (tick == 26) sound(Sound.BLOCK_TRIAL_SPAWNER_ABOUT_TO_SPAWN_ITEM, 1f, 0.6f);
        if (tick >= 24) {
            ThreadLocalRandom r = ThreadLocalRandom.current();
            for (int i = 0; i < 3; i++) dsp.spark(here.clone().add(sphere(r, 3.4 * zoom)), here, i == 0 ? Color.WHITE : LIGHT[Rarity.SECRET.ordinal()].primary(), 235, 0.18f, 7);
        }
        if (tick < until) return;
        dress(Rarity.SECRET, true);
        dsp.shockwave(here, LIGHT[Rarity.SECRET.ordinal()], 0.5, 9, 46, 14, 0.45f);
        loud(Sound.ENTITY_WARDEN_SONIC_BOOM, 1f, 0.6f);
        loud(Sound.ENTITY_WITHER_SPAWN, 0.6f, 0.6f);
        enter(Phase.HIT, 34);
    }

    // =====================================================================================
    //                                       IT BREAKS
    // =====================================================================================

    private void burstOpen() {
        enter(Phase.OPEN, skipped ? 9 : 14);
        shiver = 0;
        int rank = result.rarity().ordinal();
        Theme t = LIGHT[rank];
        gone(prompt, 3);
        prompt = null;
        gone(banner, 3);
        banner = null;
        glide(mid, 3);
        if (floating) scatter();
        dsp.flash(mid, Color.WHITE, 8f, 9);
        dsp.flash(mid, t.primary(), 6f, 14);
        dsp.blast(mid, t, 2.6f, 13);
        dsp.shockwave(mid, t, 0.4, 5.5, 32, 11, 0.32f);
        dsp.burst(mid, t, 30 + 4 * rank, 3.4, 15);
        dsp.pulse(mid, Color.WHITE, 1f, (float) (26 * zoom), 240, 8, 1, 11);
        shake();
        loud(Sound.BLOCK_VAULT_OPEN_SHUTTER, 1.2f, 1f);
        loud(Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 0.6f, 0.8f);
        // its rays fly apart, and stand around the middle like a crown
        crowned = true;
        crown = 2.1;
        pose(4);
        crown = 1.18;
        after(5, () -> pose(6));
        for (Shaft s : shafts) dsp.animate(s.d(), shaftTf(s.angle() + turned, 0.12f, 0.01f), 6, 1);
        after(8, () -> clearShafts(1));
        bar.progress(1f);
    }

    /** Light flies into the middle of the crown. */
    private void gather(int many, double far) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Theme t = LIGHT[result.rarity().ordinal()];
        for (int i = 0; i < many; i++) {
            double a = r.nextDouble(TAU);
            Location l = heart().add(right.clone().multiply(Math.cos(a) * far * zoom)).add(0, Math.sin(a) * far * zoom, 0);
            dsp.spark(l, heart(), i % 2 == 0 ? t.primary() : Color.WHITE, 240, 0.2f, 6);
        }
        if (tick % 2 == 0) dsp.sprite(heart(), Color.WHITE, 235, (float) (0.3 + 0.06 * tick), 4);
    }

    /** The rays stand in a circle that faces the player, so far from its middle. */
    private boolean crowned;
    private double crown = 1.18;

    private void choose() {
        enter(Phase.CHOOSE, 0);
        pace = skipped ? FEW_FLASHES : FLASHES;
        flashes.clear();
        flashes.addAll(manager.flashes(result, pace.length));
        flash = -1;
        nextFlash = 1;
        hero = own(dsp.item(mid.clone().add(back.clone().multiply(0.3)), Heads.of(flashes.isEmpty() ? result : flashes.get(0)), Displays.frontTf(new Quaternionf(), 0.01f), 0));
        if (hero != null) hero.setBillboard(Display.Billboard.CENTER);
        label = own(dsp.text(namePoint(), Component.text(" "), (float) zoom, Display.Billboard.CENTER, 0));
        if (flashes.isEmpty()) lock();
    }

    private void chooseTick() {
        if (tick % 2 == 0) {
            // the crown turns, slower and slower
            angle += 0.16 * (1 - flash / (double) (pace.length + 1)) + 0.02;
            pose(2);
        }
        if (tick < nextFlash) return;
        flash++;
        if (flash >= pace.length) {
            lock();
            return;
        }
        nextFlash = tick + pace[flash];
        Power p = flashes.get(flash);
        if (hero != null && hero.isValid()) {
            hero.setItemStack(Heads.of(p));
            hero.setInterpolationDelay(0);
            hero.setInterpolationDuration(0);
            hero.setTransformation(Displays.frontTf(new Quaternionf(), (float) (0.95 * zoom)));
            dsp.animate(hero, Displays.frontTf(new Quaternionf(), (float) (1.3 * zoom)), Math.max(2, pace[flash] - 1), 1);
        }
        if (label != null) label.text(Component.text(p.displayName(), readable(p.theme().primary())).decoration(TextDecoration.BOLD, true));
        double u = flash / (double) pace.length;
        dsp.sprite(mid.clone().add(back.clone().multiply(0.2)), p.theme().primary(), 160, (float) (1.5 * zoom), 3);
        sound(Sound.BLOCK_TRIPWIRE_CLICK_ON, 0.8f, 0.8f + 0.7f * (float) u);
        if (pace[flash] >= 5) sound(Sound.ENTITY_WARDEN_HEARTBEAT, 0.9f, 0.9f + 0.3f * (float) u);
    }

    /** One stays. */
    private void lock() {
        if (hero != null && hero.isValid()) hero.setItemStack(Heads.of(result));
        enter(Phase.REVEAL, 0);
        Theme t = result.theme();
        Rarity r = result.rarity();
        int rank = r.ordinal();
        Location at = heart();
        if (hero != null && hero.isValid()) {
            dsp.animate(hero, Displays.frontTf(new Quaternionf(), (float) (2.7 * zoom)), 3, 0);
            dsp.animate(hero, Displays.frontTf(new Quaternionf(), (float) (HERO * zoom)), 5, 4);
            if (plugin.getConfig().getBoolean("vfx.glow-outlines", true)) {
                hero.setGlowing(true);
                hero.setGlowColorOverride(t.rawPrimary());
            }
        }
        crown = 1.75;
        pose(3);
        crown = 1.5;
        after(4, () -> pose(5));
        dsp.flash(at, Color.WHITE, 7f, 8);
        dsp.flash(at, t.primary(), 6f, 13);
        dsp.shockwave(at, t, 0.4, 6, 34, 12, 0.34f);
        dsp.burst(at, t, 34, 3.2, 15);
        shine(t, 8 + 2 * rank);
        shake();
        loud(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        loud(t.cast(), 1f, 0.9f);
        sound(Sound.BLOCK_ANVIL_LAND, 0.5f, 0.6f);
        fanfare(Sound.BLOCK_NOTE_BLOCK_BELL, 3 + rank);
        if (result.grand()) dsp.voidHole(at.clone().add(ahead.clone().multiply(1.5)), t, 3.2f, 60);
        if (rank >= Rarity.LEGENDARY.ordinal()) {
            pillar(t, rank);
            shower(t);
        }
        // its name comes from far too big and slams down
        TextDisplay name = label;
        if (name != null && name.isValid()) {
            name.text(nameText(-1));
            name.setInterpolationDelay(0);
            name.setInterpolationDuration(0);
            name.setTransformation(scaleTf(7 * zoom));
            dsp.animate(name, scaleTf(nameSize()), 4, 1);
        }
        after(5, () -> {
            Location low = namePoint();
            double wide = result.displayName().length() * 0.075 * nameSize();
            ThreadLocalRandom q = ThreadLocalRandom.current();
            for (int i = 0; i < 16; i++) {
                double x = q.nextDouble(-1, 1);
                Location l = low.clone().add(right.clone().multiply(x * wide));
                dsp.spark(l, l.clone().add(right.clone().multiply(x * 1.3)).add(0, q.nextDouble(-0.5, 0.7), 0).add(back.clone().multiply(q.nextDouble(0.7))), i % 2 == 0 ? t.primary() : t.accent(), 240, 0.12f, 9);
            }
            shake();
            sound(Sound.ENTITY_IRON_GOLEM_ATTACK, 0.8f, 0.6f);
            sound(Sound.BLOCK_BELL_RESONATE, 0.8f, 0.8f);
        });
        // a shine runs through it
        int n = result.displayName().length();
        for (int i = 0; i <= n; i++) {
            int k = i;
            after(12 + i, () -> {
                if (label != null && label.isValid()) label.text(nameText(k < n ? k : -1));
            });
        }
        bar.name(result.title());
        bar.color(barColor(r));
        bar.progress(1f);
        moons();
        sink();
    }

    /** The crater closes, or what floats around the star flies off. */
    private void sink() {
        for (ItemDisplay d : rim) {
            if (!d.isValid()) continue;
            if (floating) dsp.animate(d, tiny(), 7, 0);
            else dsp.glide(d, d.getLocation().add(0, -0.8, 0), 9, 0);
            dsp.until(d, 14);
        }
        rim.clear();
    }

    private static final double HERO = 2.05;

    // =====================================================================================
    //                                       THE POWER
    // =====================================================================================

    private void revealTick() {
        Theme t = result.theme();
        Rarity r = result.rarity();
        int rank = r.ordinal(), skills = skipped ? 18 : 30, over = skills + (skipped ? 34 : 62);
        if (tick % 4 == 0 && tick < over + 12) {
            angle += 0.07;
            pose(4);
        }
        if (tick % 3 == 0) orbit(tick < over ? 1 : Math.max(0, 1 - (tick - over) / 12.0));
        if (tick % 22 == 6) turnShafts(22);
        // the stars of its rarity light up, one after the other
        if (tick >= 9 && tick <= 9 + 3 * r.stars() && (tick - 9) % 3 == 0) stars((tick - 9) / 3);
        if (tick == 12 + 3 * r.stars()) {
            String one = manager.oneIn(r);
            if (!one.isEmpty()) {
                odds = own(dsp.text(namePoint().add(0, -0.64 * zoom, 0), Component.text(one, NamedTextColor.GRAY), 0.01f, Display.Billboard.CENTER, 0));
                if (odds != null) dsp.animate(odds, scaleTf(0.85 * zoom), 5, 1);
            }
        }
        // its abilities come out of it: two at its sides, the ultimate on top
        for (int slot = 1; slot <= Power.SLOTS; slot++) if (tick == skills + 6 * (slot - 1)) skill(slot);
        if (tick % 5 == 0 && tick < over) {
            ThreadLocalRandom q = ThreadLocalRandom.current();
            dsp.sprite(heart().add(sphere(q, 1.3 * zoom)), q.nextBoolean() ? t.primary() : t.accent(), 230, 0.2f, 12);
        }
        int shots = !fireworks ? 0 : skipped ? (FIREWORKS[rank] + 1) / 2 : FIREWORKS[rank];
        if (tick >= 6 && (tick - 6) % 7 == 0 && (tick - 6) / 7 < shots) firework((tick - 6) / 7);
        if (fireworks && tick > 2 && tick <= 26 && tick % 2 == 0) glitter(Math.max(1, GLITTER[rank] / 12));

        // and then it takes everything in: its abilities, the light, and one ray after the other
        if (tick == over) {
            gone(banner, 6);
            banner = null;
            gone(odds, 5);
            odds = null;
            clearShafts(8);
            for (int i = 0; i < this.skills.size(); i++) absorb(this.skills.get(i), 5, 1 + i / 2 * 3);
            sound(Sound.BLOCK_TRIAL_SPAWNER_ABOUT_TO_SPAWN_ITEM, 0.9f, 0.8f);
        }
        int k = tick - over - 4;
        if (k >= 0 && k < rays.size() && rays.get(k).d.isValid()) {
            ItemDisplay ray = rays.get(k).d;
            dsp.animate(ray, tiny(), 4, 0);
            dsp.until(ray, 6);
            sound(Sound.BLOCK_AMETHYST_CLUSTER_PLACE, 0.7f, note(k));
            if (hero != null && hero.isValid()) dsp.animate(hero, Displays.frontTf(new Quaternionf(), (float) ((HERO + 0.045 * k) * zoom)), 2, 0);
            dsp.flash(heart(), k % 2 == 0 ? t.primary() : t.accent(), 1.6f + 0.1f * k, 4);
        }
        if (tick >= over + 24) goHome();
    }

    /** The things its abilities are made of come out of it and circle it. */
    private void moons() {
        Thing[] own = things(result);
        int n = own.length == 0 ? 0 : Math.max(4, own.length * 2);
        for (int i = 0; i < n; i++) {
            ItemDisplay d = own(dsp.thing(heart(), own[i % own.length], result.theme().primary(), tiny()));
            if (d == null) continue;
            d.setTeleportDuration(3);
            moons.add(new Moon(d, i * TAU / n, 2.1, 0.3));
        }
    }

    /** far: 1 = on their way around it, 0 = back in it. */
    private void orbit(double far) {
        for (Moon m : moons) {
            if (!m.d().isValid()) continue;
            double come = Math.min(1, tick / 12.0), a = m.angle() + tick * 0.075, reach = m.far() * zoom * come * far;
            Location at = heart().add(right.clone().multiply(Math.cos(a) * reach)).add(ahead.clone().multiply(Math.sin(a) * reach * 0.55))
                    .add(0, (m.high() - 0.75 * Math.sin(a)) * zoom * come * far, 0);
            m.d().teleport(at);
            Vector along = right.clone().multiply(-Math.sin(a)).add(ahead.clone().multiply(Math.cos(a) * 0.55));
            float s = (float) (Math.max(0.02, 0.66 * zoom * come * far));
            set(m.d(), new Transformation(new Vector3f(), toward(along.toVector3f().normalize()), new Vector3f(s), new Quaternionf()), 3);
        }
    }

    /** An ability comes out of the power and stays beside it: its icon and its name. */
    private void skill(int slot) {
        Theme t = result.theme();
        AbilitySpec a = plugin.powers().spec(result, slot);
        boolean ultimate = Power.isUltimateSlot(slot);
        Location at = heart().add(right.clone().multiply(slot == 1 ? -3.0 * zoom : slot == 2 ? 3.0 * zoom : 0)).add(0, (ultimate ? 2.0 : 0.2) * zoom, 0);
        if (at.getY() - base.getY() > ceiling - 0.5) at.setY(base.getY() + ceiling - 0.5);
        ItemDisplay icon = own(dsp.item(heart(), Heads.of(result, slot), Displays.orbTf(new Quaternionf(), 0.01f), 0));
        TextDisplay name = own(dsp.text(heart(), Component.text(a.name(), t.text()).decoration(TextDecoration.BOLD, ultimate), 0.01f, Display.Billboard.CENTER, 0));
        if (icon != null) {
            icon.setBillboard(Display.Billboard.CENTER);
            dsp.glide(icon, at, 5, 1);
            dsp.animate(icon, Displays.orbTf(new Quaternionf(), (float) ((ultimate ? 1.25 : 1.05) * zoom)), 6, 1);
            skills.add(icon);
        }
        if (name != null) {
            dsp.glide(name, at.clone().add(0, (ultimate ? -1.0 : -0.86) * zoom, 0).add(back.clone().multiply(ultimate ? 0.7 : 0.1)), 5, 1);
            dsp.animate(name, scaleTf((ultimate ? 1.25 : 1.15) * zoom), 6, 1);
            skills.add(name);
        }
        dsp.spark(heart(), at, t.accent(), 240, 0.22f, 5);
        after(5, () -> {
            dsp.burst(at, t, 8, 0.8, 8);
            dsp.flash(at, t.primary(), 1.5f, 5);
        });
        sound(Sound.BLOCK_END_PORTAL_FRAME_FILL, 0.8f, note(4 + 2 * slot));
    }

    private void absorb(Display d, int ticks, int delay) {
        if (d == null || !d.isValid()) return;
        dsp.glide(d, heart(), ticks, delay);
        dsp.animate(d, d instanceof TextDisplay ? scaleTf(0.01) : tiny(), ticks, delay);
        dsp.until(d, ticks + delay + 2);
    }

    /** The stars of its rarity: n of them shine, and once all do, its name stands next to them. */
    private void stars(int n) {
        Rarity r = result.rarity();
        Component text = Component.text("★".repeat(n), clear(r)).append(Component.text("★".repeat(Math.max(0, r.stars() - n)), TextColor.color(0x3A3547)));
        if (n >= r.stars()) text = Component.text("★".repeat(r.stars()) + " " + r.label().toUpperCase(Locale.ROOT) + " " + "★".repeat(r.stars()), clear(r)).decoration(TextDecoration.BOLD, true);
        if (banner == null || !banner.isValid()) banner = own(dsp.text(namePoint().add(0, -0.32 * zoom, 0), text, (float) (1.05 * zoom), Display.Billboard.CENTER, 0));
        else banner.text(text);
        sound(Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, note(5 + n));
    }

    // =====================================================================================
    //                                       IT COMES HOME
    // =====================================================================================

    private void goHome() {
        enter(Phase.HOME, 0);
        gone(label, 5);
        label = null;
        for (Moon m : moons) dsp.remove(m.d());
        moons.clear();
        for (Piece p : rays) dsp.remove(p.d);
        rays.clear();
        dsp.flash(heart(), result.theme().primary(), 4f, 8);
        if (hero != null && hero.isValid()) dsp.animate(hero, Displays.frontTf(new Quaternionf(), (float) (0.9 * zoom)), 4, 0);
        sound(Sound.ENTITY_PHANTOM_SWOOP, 1f, 1.1f);
        if (clearing != null) clearing.close();
        if (dark) plugin.engine().day(player);
        if (stormy) player.resetPlayerWeather();
        stormy = false;
    }

    private void homeTick() {
        Theme t = result.theme();
        Location feet = player.getLocation(), home = plugin.aura().home(player);
        // around them, past their right ear, behind their back and to where their orb floats (or into them, if they have none)
        double rad = Math.toRadians(feet.getYaw());
        Vector front = new Vector(-Math.sin(rad), 0, Math.cos(rad)), side = new Vector(-front.getZ(), 0, front.getX());
        if (hero != null && hero.isValid()) {
            Location to = tick == 1 ? feet.clone().add(side.clone().multiply(1.6)).add(front.clone().multiply(1.4)).add(0, 1.7, 0)
                    : tick == 7 ? feet.clone().add(front.clone().multiply(-1.5)).add(side.clone().multiply(0.3)).add(0, 1.8, 0)
                    : tick == 12 ? home != null ? home : feet.clone().add(0, 1.1, 0) : null;
            if (to != null) dsp.glide(hero, to, tick == 1 ? 6 : 5, 0);
            if (tick % 2 == 0) dsp.sprite(hero.getLocation(), tick % 4 == 0 ? t.primary() : t.accent(), 230, 0.3f, 10);
        }
        if (tick == 7) sound(Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.7f, 0.6f);
        if (tick < 18) return;
        Location last = home != null ? home : feet.add(0, 1.1, 0);
        dsp.burst(last, t, 14, 1.2, 10);
        dsp.pulse(last, t.accent(), 0.4f, 9f, 230, 7, 1, 9);
        chord(Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f, 0);
        finish();
    }

    private void finish() {
        stop();
        cleanup();
        manager.finished(player);
        plugin.powers().setRolling(player, false);
        Reveal.play(plugin, player, result, true);
    }

    @Override
    public void stop() {
        done = true;
        try {
            cancel();
        } catch (IllegalStateException ignored) {
            // it never started
        }
    }

    @Override
    public void cleanup() {
        done = true;
        for (Display d : scene) dsp.remove(d);
        scene.clear();
        rocks.clear();
        rays.clear();
        shafts.clear();
        moons.clear();
        rim.clear();
        corona.clear();
        skills.clear();
        if (bar != null) player.hideBossBar(bar);
        if (!player.isOnline()) return;
        if (clearing != null) clearing.close();
        if (dark) plugin.engine().day(player);
        if (stormy) player.resetPlayerWeather();
        stormy = false;
    }

    // =====================================================================================
    //                                       SHAPES
    // =====================================================================================

    /** How big a plate of the shell is, and how far from the middle of the star its own middle is. */
    private static final double ROCK = 1.66;
    private static final double ROCK_OUT = 0.78;
    /** How much bigger than one block its longest ray is. */
    private static final double RAY = 1.3;

    private Quaternionf spin() { return new Quaternionf().rotationX(0.35f).rotateY((float) angle).rotateZ(0.2f); }

    /** Every piece of the star goes to its place, in so many ticks. */
    private void pose(int ticks) {
        Quaternionf s = spin();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        float jx = 0, jy = 0, jz = 0;
        if (shiver > 0) {
            jx = (float) (r.nextGaussian() * shiver);
            jy = (float) (r.nextGaussian() * shiver);
            jz = (float) (r.nextGaussian() * shiver);
        }
        for (Piece p : rocks) if (p.d.isValid()) set(p.d, rockTf(p, s, jx, jy, jz), ticks);
        for (int i = 0; i < rays.size(); i++) {
            Piece p = rays.get(i);
            if (!p.d.isValid()) continue;
            set(p.d, crowned ? crownTf(p, i) : rayTf(p, s, jx, jy, jz), ticks);
        }
    }

    private Transformation rockTf(Piece p, Quaternionf spin, float jx, float jy, float jz) {
        float s = (float) (ROCK * zoom * rocky);
        Vector3f to = spin.transform(new Vector3f(p.dir)).mul((float) (ROCK_OUT * zoom * rocky)).add(jx, jy, jz);
        return new Transformation(to, new Quaternionf(spin).mul(p.turn), new Vector3f(s), new Quaternionf());
    }

    private Transformation rayTf(Piece p, Quaternionf spin, float jx, float jy, float jz) {
        float length = (float) (p.length * size * zoom * RAY), wide = (float) (Math.min(1, 0.35 + 0.65 * size) * (p.length > 1 ? 0.92 : 0.8) * zoom * RAY * Math.min(1, size * 4));
        Vector3f to = spin.transform(new Vector3f(p.dir)).mul(length * 0.5f + 0.02f).add(jx, jy, jz);
        return new Transformation(to, new Quaternionf(spin).mul(p.turn), new Vector3f(Math.max(0.01f, wide), Math.max(0.01f, wide), Math.max(0.01f, length)), new Quaternionf());
    }

    /** A ray in the crown: it stands on a circle that faces the player, and points away from its middle. */
    private Transformation crownTf(Piece p, int i) {
        double a = angle + i * TAU / Math.max(1, rays.size());
        boolean big = i % 2 == 0;
        Vector out = right.clone().multiply(Math.cos(a)).add(new Vector(0, Math.sin(a), 0));
        float length = (float) ((big ? 1.1 : 0.7) * zoom), wide = (float) ((big ? 0.85 : 0.62) * zoom);
        Vector3f d = out.toVector3f();
        return new Transformation(new Vector3f(d).mul((float) (crown * zoom + length / 2)), toward(d), new Vector3f(wide, wide, length), new Quaternionf());
    }

    /** Turns something so that its front (+z) looks this way. */
    private static Quaternionf toward(Vector3f d) {
        return new Quaternionf().rotationYXZ((float) Math.atan2(d.x, d.z), (float) Math.atan2(-d.y, Math.hypot(d.x, d.z)), 0f);
    }

    /** Every piece of the star flies there, in so many ticks. */
    private void glide(Location to, int ticks) {
        here = to.clone();
        for (Piece p : rocks) dsp.glide(p.d, to, ticks, 0);
        for (Piece p : rays) dsp.glide(p.d, to, ticks, 0);
    }

    private static void set(Display d, Transformation tf, int ticks) {
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(tf);
    }

    /** From Legendary up, the pieces of the crater's rim float around the star. */
    private void lift() {
        if (floating) return;
        floating = true;
        // (the words stay where nothing flies in front of them)
        if (prompt != null) dsp.glide(prompt, mid.clone().add(0, -1.3 * zoom, 0).add(back.clone().multiply(1.3)), 6, 0);
        for (ItemDisplay d : rim) if (d.isValid()) dsp.glide(d, mid, 12, 0);
        orbitRim(12);
    }

    /** It bursts, and what floated around it flies away. */
    private void scatter() {
        for (ItemDisplay d : rim) {
            if (!d.isValid()) continue;
            Transformation t = d.getTransformation();
            Vector3f out = new Vector3f(t.getTranslation()).mul(2.6f).add(0, -0.4f, 0);
            dsp.animate(d, new Transformation(out, new Quaternionf(t.getLeftRotation()).rotateXYZ(1.4f, 0.8f, 0.5f), new Vector3f(0.01f), new Quaternionf()), 11, 0);
            dsp.until(d, 13);
        }
        rim.clear();
    }

    private void orbitRim(int ticks) {
        for (int i = 0; i < rim.size(); i++) {
            ItemDisplay d = rim.get(i);
            if (!d.isValid()) continue;
            double a = i * TAU / rim.size() - angle * 0.6, far = (1.75 + 0.2 * (i % 3)) * zoom;
            float big = (float) ((0.42 + 0.12 * (i % 3)) * zoom);
            // (those that come past in front of it are lower, so that they never hide it)
            double front = Math.max(0, Math.cos(a) * back.getX() + Math.sin(a) * back.getZ());
            Vector3f to = new Vector3f((float) (Math.cos(a) * far), (float) ((-1.35 - 0.4 * front + 0.2 * Math.sin(a * 3)) * zoom), (float) (Math.sin(a) * far));
            set(d, new Transformation(to, new Quaternionf().rotationXYZ((float) a * 1.3f + i, (float) a, i), new Vector3f(big), new Quaternionf()), ticks);
        }
    }

    // ------------------------------------------------------------------ light behind it

    private float turned;

    /** Shafts of light come out from behind it, so many of them. */
    private void shine(Theme t, int n) {
        clearShafts(5);
        turned = 0;
        float length = (float) ((1.9 + 0.09 * n) * zoom);
        for (int i = 0; i < n; i++) {
            float a = (float) (i * TAU / n);
            TextDisplay d = own(dsp.light(mid.clone().add(ahead.clone().multiply(0.7)), LightFont.Pic.RAY, i % 2 == 0 ? t.primary() : t.accent(), 70 + 6 * n, shaftTf(a, 0.12f, 0.01f), Display.Billboard.CENTER, 0));
            if (d == null) continue;
            shafts.add(new Shaft(d, a));
            dsp.animate(d, shaftTf(a, (float) (0.13 * zoom), length * (i % 2 == 0 ? 1.25f : 0.9f)), 7, 1);
        }
    }

    private void turnShafts(int ticks) {
        turned += 0.4f;
        int n = shafts.size();
        float length = (float) ((1.9 + 0.09 * n) * zoom);
        for (int i = 0; i < n; i++) {
            Shaft s = shafts.get(i);
            if (s.d().isValid()) set(s.d(), shaftTf(s.angle() + turned, (float) (0.13 * zoom), length * (i % 2 == 0 ? 1.25f : 0.9f)), ticks);
        }
    }

    private void clearShafts(int ticks) {
        for (Shaft s : shafts) {
            if (!s.d().isValid()) continue;
            dsp.animate(s.d(), shaftTf(s.angle() + turned, 0.01f, 0.01f), ticks, 0);
            dsp.until(s.d(), ticks + 2);
        }
        shafts.clear();
    }

    private static Transformation shaftTf(float a, float wide, float length) {
        Quaternionf q = new Quaternionf().rotationZ(a);
        return Displays.quadTf(q, wide, length, q.transform(new Vector3f(0f, length / 2f, 0f)));
    }

    /** From Legendary up: a pillar of light into the sky. */
    private void pillar(Theme t, int rank) {
        dsp.pillar(base.clone(), t.primary(), 130, 1.3f + 0.4f * (rank - 3), 24f, 4, 40);
        dsp.pillar(base.clone(), t.accent(), 235, 0.4f, 26f, 3, 34);
    }

    /** From Legendary up: light rains down around the player for two seconds. */
    private void shower(Theme t) {
        if (!fireworks) return;
        Location feet = player.getLocation();
        double top = Math.min(headroom(feet) - 0.3, 4.2);
        if (top < 1.6) return;
        for (int wave = 0; wave < 9; wave++) {
            after(1 + wave * 5, () -> {
                ThreadLocalRandom r = ThreadLocalRandom.current();
                for (int i = 0; i < 4; i++) {
                    double a = r.nextDouble(TAU), far = r.nextDouble(0.8, 3);
                    Location up = feet.clone().add(Math.cos(a) * far, top, Math.sin(a) * far), low = up.clone();
                    low.setY(feet.getY() + 0.1);
                    dsp.spark(up, low, r.nextInt(3) == 0 ? Color.WHITE : t.primary(), 235, 0.1f, 18 + r.nextInt(8));
                }
            });
        }
    }

    private void glitter(int n) {
        double top = Math.min(ceiling - 0.3, 5);
        if (top < 1.4) return;
        Theme t = result.theme();
        Color[] colours = {t.primary(), t.accent(), rarityColor(result.rarity()), Color.WHITE};
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < n; i++) {
            Location up = base.clone().add(right.clone().multiply(r.nextDouble(-3.4, 3.4))).add(back.clone().multiply(r.nextDouble(-0.6, 1.8))).add(0, top, 0);
            Location low = up.clone().add(r.nextDouble(-0.7, 0.7), 0, r.nextDouble(-0.7, 0.7));
            low.setY(base.getY() + 0.1);
            dsp.spark(up, low, colours[r.nextInt(colours.length)], 235, 0.09f + r.nextFloat() * 0.07f, 22 + r.nextInt(10));
        }
    }

    /** A firework of light: it goes up beside the scene and bursts. It is only light, so it hurts nobody. */
    private void firework(int k) {
        double top = Math.min(ceiling - 0.5, 6.4);
        if (top < 3.4) return;
        Theme t = k % 2 == 0 ? result.theme() : LIGHT[result.rarity().ordinal()];
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location at = base.clone().add(right.clone().multiply((k % 2 == 0 ? 1 : -1) * r.nextDouble(2.6, 4.8))).add(ahead.clone().multiply(r.nextDouble(0.2, 1.6))).add(0, r.nextDouble(top - 1.6, top), 0);
        Location low = at.clone();
        low.setY(base.getY() + 0.2);
        int up = 7 + r.nextInt(4);
        dsp.spark(low, at, t.accent(), 240, 0.2f, up);
        Sounds.playTo(player, low, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.8f, 0.9f + r.nextFloat() * 0.3f);
        after(up + 1, () -> {
            dsp.flash(at, Color.WHITE, 2f, 4);
            dsp.burst(at, t, 20, 1.9, 13);
            dsp.pulse(at, t.primary(), 0.5f, 13f, 230, 7, 1, 10);
            Sounds.playTo(player, at, k % 3 == 0 ? Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST : Sound.ENTITY_FIREWORK_ROCKET_BLAST, 1f, 0.9f + r.nextFloat() * 0.2f);
        });
    }

    /** A shooting star, far away. */
    private void farStar() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location a = base.clone().add(ahead.clone().multiply(r.nextDouble(28, 40))).add(right.clone().multiply(r.nextDouble(-26, 26))).add(0, r.nextDouble(18, 28), 0);
        Location b = a.clone().add(right.clone().multiply(r.nextBoolean() ? 10 : -10)).add(0, -6, 0);
        dsp.spark(a, b, r.nextInt(3) == 0 && shown != null ? LIGHT[shown.ordinal()].primary() : Color.WHITE, 235, 0.55f, 9);
    }

    // =====================================================================================
    //                                       WORDS, SOUNDS, HELPERS
    // =====================================================================================

    /** What a power's abilities are made of. */
    private static Thing[] things(Power p) {
        return switch (p) {
            case EREBUS -> new Thing[]{Thing.VOID_EYE, Thing.VOID_SHARD, Thing.TOOTH};
            case UMBRA -> new Thing[]{Thing.SUN, Thing.MOON};
            case STARFALL -> new Thing[]{Thing.MORNINGSTAR, Thing.STAR};
            case PANDORA -> new Thing[]{Thing.DIE, Thing.JESTER, Thing.JACKBOX};
            case AEON -> new Thing[]{Thing.PENDULUM, Thing.CLOCK_HAND};
            case ODINSON -> new Thing[]{Thing.HAMMER, Thing.SERPENT_HEAD};
            case FENRIR -> new Thing[]{Thing.WOLF, Thing.LINK};
            case DJINN -> new Thing[]{Thing.LAMP, Thing.FIST};
            case CIPHER -> new Thing[]{Thing.DISK, Thing.SCISSOR};
            case ASHBORN -> new Thing[]{Thing.PHOENIX, Thing.EGG};
            case TENGU -> new Thing[]{Thing.MASK, Thing.FEATHER, Thing.FAN};
            case DRAKON -> new Thing[]{Thing.DRAGON_HEAD, Thing.DRAGON};
            case REAPER -> new Thing[]{Thing.SCYTHE, Thing.CANDLE};
            case SERAPH -> new Thing[]{Thing.LANCE, Thing.FEATHER};
            case NIGHTFALL -> new Thing[]{Thing.SICKLE_MOON, Thing.NAIL};
            case GRAVITON -> new Thing[]{Thing.WEIGHT, Thing.SLAB};
            case GRIMOIRE -> new Thing[]{Thing.BOOK, Thing.QUILL, Thing.PAGE};
            case ECHO -> new Thing[]{Thing.NOTE, Thing.MOUTH};
            case ALCHEMIST -> new Thing[]{Thing.FLASK, Thing.BREW, Thing.GOLD_MAN};
            case WRAITH -> new Thing[]{Thing.GHOST, Thing.LANTERN, Thing.DAGGER};
            case VAMPIRE -> new Thing[]{Thing.BAT, Thing.CHALICE, Thing.COFFIN};
            case GEODE -> new Thing[]{Thing.CRYSTAL, Thing.PRISM, Thing.SHARD};
            case MIASMA -> new Thing[]{Thing.TOAD, Thing.WASP, Thing.BEAK};
            case VOLT -> new Thing[]{Thing.COIL};
            case EMBER -> new Thing[]{Thing.COAL, Thing.VOLCANO};
            case GLACIER -> new Thing[]{Thing.SNOWBALL, Thing.ICICLES, Thing.COTTAGE};
            case TREMOR -> new Thing[]{Thing.BOULDER, Thing.PILLAR};
            case ZEPHYR -> new Thing[]{Thing.CLOUD, Thing.WIND};
            case BRAMBLE -> new Thing[]{Thing.JAW, Thing.TREE, Thing.VINE};
            case TORRENT -> new Thing[]{Thing.TENTACLE, Thing.BREAKER};
        };
    }

    /** Words that come from close by, too big, and slam into their place over the star. */
    private void slam(Component text, double scale) {
        gone(banner, 1);
        Location at = mid.clone().add(0, 1.95 * zoom, 0).add(back.clone().multiply(0.4));
        if (at.getY() - base.getY() > ceiling - 0.3) at.setY(base.getY() + ceiling - 0.3);
        banner = own(dsp.text(at, text, (float) (scale * 3.6 * zoom), Display.Billboard.CENTER, 0));
        if (banner != null) dsp.animate(banner, scaleTf(scale * zoom), 4, 1);
    }

    private Location heart() { return mid.clone().add(back.clone().multiply(0.3)); }

    private Location namePoint() { return mid.clone().add(0, -1.55 * zoom, 0).add(back.clone().multiply(0.9)); }

    /** Long names are smaller. */
    private double nameSize() { return Math.min(2.5, 17.0 / Math.max(1, result.displayName().length())) * zoom; }

    /** Its name in the power's colours from one end to the other, with one letter that shines (-1: none). */
    private Component nameText(int shines) {
        String name = result.displayName().toUpperCase(Locale.ROOT);
        TextColor a = readable(result.theme().primary()), b = readable(result.theme().accent());
        TextComponent.Builder out = Component.text().decoration(TextDecoration.BOLD, true);
        for (int i = 0; i < name.length(); i++) {
            TextColor c = i == shines || i == shines - 1 && shines > 0 ? NamedTextColor.WHITE : TextColor.color(mix(a.value(), b.value(), name.length() < 2 ? 0 : i / (double) (name.length() - 1)));
            out.append(Component.text(String.valueOf(name.charAt(i)), c));
        }
        return out.build();
    }

    /** Whoever is close by hears how far it went. */
    private void nearby(Rarity r) {
        Component text = Component.text("✦ " + player.getName() + "'s star turned ", NamedTextColor.GRAY).append(r.display());
        for (Player o : player.getWorld().getPlayers()) {
            if (o.equals(player) || o.getLocation().distanceSquared(player.getLocation()) > 48 * 48) continue;
            plugin.hud().news(o, text, r.color(), 60, -1);
        }
    }

    private <T extends Display> T own(T d) {
        if (d != null) scene.add(d);
        return d;
    }

    private void gone(Display d, int ticks) {
        if (d == null || !d.isValid()) return;
        dsp.animate(d, scaleTf(0.01), ticks, 0);
        dsp.until(d, ticks + 2);
    }

    /** In so many ticks, unless the roll is over or jumped ahead by then. */
    private void after(int ticks, Runnable what) {
        int now = epoch;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!done && epoch == now && player.isOnline() && !away()) what.run();
        }, Math.max(1, ticks));
    }

    /** The player's view shakes a little. (It is the shake of a hit without the hit: nothing is hurt, and nothing turns red.) */
    private void shake() { player.sendHurtAnimation(ThreadLocalRandom.current().nextFloat() * 360f); }

    private void sound(Sound s, float volume, float pitch) { Sounds.playTo(player, s, volume, clampPitch(pitch)); }

    /** A sound that whoever is close by hears too. */
    private void loud(Sound s, float volume, float pitch) {
        sound(s, volume, pitch);
        for (Player o : mid.getWorld().getPlayers()) {
            if (!o.equals(player) && o.getLocation().distanceSquared(mid) < 32 * 32) Sounds.playTo(o, mid, s, SoundCategory.PLAYERS, volume, clampPitch(pitch));
        }
    }

    private static float clampPitch(float p) { return Math.max(0.5f, Math.min(2f, p)); }

    /** The harmonic minor scale from the lowest pitch a sound can have (0) to the highest (14). */
    private static float note(int degree) {
        int d = Math.max(0, Math.min(14, degree));
        return (float) (0.5 * Math.pow(2, (12 * (d / 7) + SCALE[d % 7]) / 12.0));
    }

    /** Three notes at once; every rarity a step higher. */
    private void chord(Sound instrument, float volume, int step) {
        for (int k = 0; k < 3; k++) sound(instrument, volume, note(3 + step + 2 * k));
    }

    private void fanfare(Sound instrument, int notes) {
        int n = Math.min(notes, FANFARE.length);
        for (int i = 0; i < n; i++) {
            float pitch = note(FANFARE[FANFARE.length - n + i]);
            after(1 + 2 * i, () -> sound(instrument, 0.9f, pitch));
        }
    }

    private static Vector sphere(ThreadLocalRandom r, double far) {
        Vector v = new Vector(r.nextGaussian(), r.nextGaussian(), r.nextGaussian());
        return v.lengthSquared() < 1e-6 ? new Vector(0, far, 0) : v.normalize().multiply(far);
    }

    private static Location between(Location a, Location b, double u) {
        return a.clone().add(b.toVector().subtract(a.toVector()).multiply(u));
    }

    private static Color rarityColor(Rarity r) { return Color.fromRGB(r.color().value()); }

    private static BossBar.Color barColor(Rarity r) {
        return switch (r) {
            case COMMON -> BossBar.Color.WHITE;
            case RARE -> BossBar.Color.BLUE;
            case EPIC -> BossBar.Color.PURPLE;
            case LEGENDARY -> BossBar.Color.YELLOW;
            case MYTHIC -> BossBar.Color.RED;
            case SECRET -> BossBar.Color.PINK;
        };
    }

    private static Transformation tiny() { return new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.01f), new Quaternionf()); }

    private static Transformation scaleTf(double s) {
        return new Transformation(new Vector3f(), new Quaternionf(), new Vector3f((float) s), new Quaternionf());
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    /** A colour that can be read in front of the night. */
    /** A rarity's colour, a little lighter: it has to be read in the middle of the night. */
    private static TextColor clear(Rarity r) { return TextColor.color(mix(r.color().value(), 0xFFFFFF, r == Rarity.SECRET ? 0.36 : 0.2)); }

    private static TextColor readable(Color c) {
        int rgb = c.asRGB();
        double bright = (0.299 * (rgb >> 16 & 255) + 0.587 * (rgb >> 8 & 255) + 0.114 * (rgb & 255)) / 255;
        return TextColor.color(bright >= 0.45 ? rgb : mix(rgb, 0xFFFFFF, 0.5));
    }

    private static int mix(int a, int b, double t) {
        int r = (int) Math.round((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t), g = (int) Math.round((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t);
        return r << 16 | g << 8 | (int) Math.round((a & 255) * (1 - t) + (b & 255) * t);
    }
}
