package dev.blazenyx.replaycam;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import dev.blazenyx.replaycam.core.Clip;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Shows a clip on the client only: ghost entities and temporary block states. */
public final class Scene {
    private static Scene active;
    private final Clip clip;
    private final ClientLevel level;
    private final Map<String, Entity> ghosts = new HashMap<>();
    private final Map<BlockPos, BlockState> real = new LinkedHashMap<>();
    private final Map<BlockPos, BlockState> initial = new LinkedHashMap<>();
    private final Map<Entity, PlayerInfo> infos = new HashMap<>();
    private final Map<Entity, Integer> parts = new HashMap<>();
    private static boolean applying, playingSound;
    private int next, nextSound;
    private int ids = -100000;
    private double last;

    public Scene(Clip clip, ClientLevel level) {
        this.clip = clip;
        this.level = level;
        for (Clip.Change c : clip.blocks) {
            BlockPos pos = new BlockPos(c.x(), c.y(), c.z());
            real.putIfAbsent(pos, level.getBlockState(pos));
            initial.putIfAbsent(pos, Block.stateById(c.from()));
        }
        initial.forEach(this::set);
        active = this;
    }

    /** True for real entities that must not be drawn while a clip is shown. */
    public static boolean hides(Entity e, double camX, double camY, double camZ) {
        if (active == null) return false;
        if (!active.ghosts.containsValue(e)) return true;
        // A ghost whose head surrounds the camera (first-person view) would block the picture.
        double dx = e.getX() - camX, dy = e.getEyeY() - camY, dz = e.getZ() - camZ;
        return dx * dx + dy * dy + dz * dz < 0.36;
    }

    public static PlayerInfo info(Object ghost) {
        return active == null ? null : active.infos.get(ghost);
    }

    /** Bit mask of the outer skin layers, or null if the entity is not a ghost. */
    public static Integer parts(Object ghost) {
        return active == null ? null : active.parts.get(ghost);
    }

    public static boolean playingSound() { return playingSound; }

    /** A real block update arrived while the clip is shown: restore to this state later. */
    public static void realChange(Level where, BlockPos pos, BlockState state) {
        if (active != null && !applying && where == active.level && active.real.containsKey(pos))
            active.real.put(pos.immutable(), state);
    }

    public void apply(double t) {
        if (t < last) {
            initial.forEach(this::set);
            next = 0;
            nextSound = 0;
        }
        last = t;
        while (next < clip.blocks.size() && clip.blocks.get(next).tick() <= t) {
            Clip.Change c = clip.blocks.get(next++);
            set(new BlockPos(c.x(), c.y(), c.z()), Block.stateById(c.to()));
        }
        clip.actors.forEach((key, samples) -> {
            Clip.Sample s = Clip.at(samples, t);
            Entity g = ghosts.get(key);
            if (s == null) {
                if (g != null) remove(ghosts.remove(key));
                return;
            }
            if (g == null) {
                g = create(key, s);
                if (g == null) return;
                ghosts.put(key, g);
            }
            g.snapTo(s.x(), s.y(), s.z(), s.yaw(), s.pitch());
            g.setOldPosAndRot();
            if (g instanceof LivingEntity living) {
                living.setYHeadRot(s.head());
                living.setYBodyRot(s.yaw());
                if (s.swing() && !living.swinging) living.swing(InteractionHand.MAIN_HAND);
            }
        });
    }

    /** Plays the sounds that are due, for live viewing. Exports mix their audio separately. */
    public void playSounds(double t) {
        while (nextSound < clip.sounds.size() && clip.sounds.get(nextSound).tick() <= t) {
            Clip.Noise n = clip.sounds.get(nextSound++);
            if (t - n.tick() > 2) continue;
            playingSound = true;
            level.playLocalSound(n.x(), n.y(), n.z(), SoundEvent.createVariableRangeEvent(Identifier.parse(n.event())),
                    SoundSource.valueOf(n.source()), n.volume(), n.pitch(), false);
            playingSound = false;
        }
    }

    private Entity create(String key, Clip.Sample s) {
        Entity e;
        if (s.type().equals("minecraft:player")) {
            e = new RemotePlayer(level, new GameProfile(UUID.randomUUID(), s.name()));
            Clip.Skin skin = clip.skins.get(key);
            UUID original = UUID.fromString(key);
            PlayerInfo info = null;
            if (skin != null && !skin.textures().isEmpty()) {
                Property property = new Property("textures", skin.textures(),
                        skin.signature().isEmpty() ? null : skin.signature());
                info = new PlayerInfo(new GameProfile(original, s.name(),
                        new PropertyMap(ImmutableMultimap.of("textures", property))), false);
            } else if (Minecraft.getInstance().getConnection() != null) {
                info = Minecraft.getInstance().getConnection().getPlayerInfo(original);
            }
            if (info != null) infos.put(e, info);
            parts.put(e, skin != null ? skin.parts() : 127);
        } else {
            var type = EntityType.byString(s.type()).orElse(null);
            e = type == null ? null : type.create(level, EntitySpawnReason.LOAD);
        }
        if (e == null) return null;
        e.setId(ids--);
        e.setNoGravity(true);
        e.snapTo(s.x(), s.y(), s.z(), s.yaw(), s.pitch());
        level.addEntity(e);
        return e;
    }

    private void remove(Entity e) {
        level.removeEntity(e.getId(), Entity.RemovalReason.DISCARDED);
    }

    private void set(BlockPos pos, BlockState state) {
        applying = true;
        level.setBlock(pos, state, 19);
        applying = false;
    }

    public void close() {
        ghosts.values().forEach(this::remove);
        ghosts.clear();
        real.forEach(this::set);
        active = null;
    }
}
