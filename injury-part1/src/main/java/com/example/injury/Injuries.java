package com.example.injury;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.*;
import net.minecraft.entity.passive.*;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.*;

public class Injuries {
    public static final Identifier SYNC = new Identifier("injury", "injuries");
    public static final int PARTS = 6, TYPES = 5, SIZE = PARTS * TYPES;
    static final int HEAD = 0, BODY = 1, RARM = 2, LARM = 3, RLEG = 4, LLEG = 5;
    static final int SCRAPE = 0, CUT = 1, BRUISE = 2, BURN = 3, FROST = 4;
    private static final Random RANDOM = new Random();
    private static final Map<UUID, State> STATES = new HashMap<>();
    private static int ticks;

    private static class State {
        final byte[] level = new byte[SIZE];
        final int[] heal = new int[SIZE];
        final Map<String, Integer> cooldown = new HashMap<>();
        Vec3d last;
        double lastSpeed, lastDy;
        boolean wasSprinting, wasOnGround = true;
    }

    private static State state(PlayerEntity p) {
        return STATES.computeIfAbsent(p.getUuid(), id -> new State());
    }

    private static boolean ready(State s, String event, int delay) {
        if (s.cooldown.getOrDefault(event, 0) > ticks) return false;
        s.cooldown.put(event, ticks + delay);
        return true;
    }

    private static void hurt(PlayerEntity p, int part, int type, int level) {
        State s = state(p);
        int i = part * TYPES + type;
        s.level[i] = (byte) Math.min(3, Math.max(level, s.level[i] + (level >= s.level[i] ? 1 : 0)));
        s.heal[i] = 20 * 120;
    }

    private static int arm() { return RANDOM.nextBoolean() ? RARM : LARM; }
    private static int leg() { return RANDOM.nextBoolean() ? RLEG : LLEG; }
    private static int any() { return RANDOM.nextInt(PARTS); }

    private static void say(PlayerEntity p, String text) {
        p.sendMessage(Text.literal(text), true);
    }

    private static void effect(PlayerEntity p, StatusEffect e, int time, int amp) {
        p.addStatusEffect(new StatusEffectInstance(e, time, amp));
    }

    public static void heal(PlayerEntity p) {
        State s = state(p);
        Arrays.fill(s.level, (byte) 0);
        p.removeStatusEffect(StatusEffects.SLOWNESS);
    }

    // Stumbling and falling: force 1 = light, 2 = medium, 3 = hard
    private static void trip(ServerPlayerEntity p, int force, String text) {
        say(p, text);
        if (force == 1) {
            if (RANDOM.nextInt(3) == 0) hurt(p, leg(), SCRAPE, 1);
            effect(p, StatusEffects.SLOWNESS, 20, 1);
        } else {
            hurt(p, RLEG, SCRAPE, force - 1);
            hurt(p, LLEG, SCRAPE, force - 1);
            hurt(p, arm(), SCRAPE, force - 1);
            if (force == 3) hurt(p, HEAD, SCRAPE, 1);
            effect(p, StatusEffects.SLOWNESS, 30 * force, 2);
            Vec3d look = p.getRotationVector();
            p.addVelocity(look.x * 0.2 * force, 0.15, look.z * 0.2 * force);
            p.velocityModified = true;
        }
        p.getWorld().playSound(null, p.getBlockPos(), SoundEvents.ENTITY_PLAYER_HURT, SoundCategory.PLAYERS, 0.7f, 1f);
    }

    private static void damaged(ServerPlayerEntity p, DamageSource src, float amount) {
        State s = state(p);
        Entity a = src.getAttacker();
        int lv = amount < 4 ? 1 : amount < 9 ? 2 : 3;
        if (!ready(s, src.getName(), 30)) return;

        if (src.isOf(DamageTypes.FALL)) {
            if (amount <= 2) {
                hurt(p, leg(), SCRAPE, 1); say(p, "ลงพื้นพลาด เข่าถลอกนิดหน่อย");
            } else if (amount <= 6) {
                hurt(p, RLEG, SCRAPE, 2); hurt(p, LLEG, SCRAPE, 2); hurt(p, arm(), SCRAPE, 1);
                say(p, "ล้ม! เข่ากับมือถลอก"); effect(p, StatusEffects.SLOWNESS, 100, 0);
            } else {
                hurt(p, RLEG, SCRAPE, 3); hurt(p, LLEG, SCRAPE, 3); hurt(p, RARM, SCRAPE, 2); hurt(p, LARM, SCRAPE, 2);
                hurt(p, leg(), BRUISE, 3); hurt(p, BODY, BRUISE, 2);
                say(p, "ตกแรงมาก! ขาเจ็บจนเดินกะเผลก"); effect(p, StatusEffects.SLOWNESS, 400, 1);
            }
        } else if (src.isOf(DamageTypes.FLY_INTO_WALL)) {
            hurt(p, HEAD, BRUISE, lv); hurt(p, BODY, SCRAPE, lv); say(p, "บินอัดกำแพง!");
            effect(p, StatusEffects.NAUSEA, 120, 0);
        } else if (src.isOf(DamageTypes.CACTUS)) {
            hurt(p, any(), CUT, 1); say(p, "โดนหนามกระบองเพชรตำ");
        } else if (src.isOf(DamageTypes.SWEET_BERRY_BUSH)) {
            hurt(p, leg(), CUT, 1); say(p, "พุ่มเบอร์รี่ข่วนขา");
        } else if (src.isOf(DamageTypes.LAVA)) {
            hurt(p, RLEG, BURN, 3); hurt(p, LLEG, BURN, 3); hurt(p, BODY, BURN, 2); say(p, "ลาวาลวก!");
        } else if (src.isOf(DamageTypes.HOT_FLOOR)) {
            hurt(p, leg(), BURN, 1); say(p, "เหยียบของร้อน เท้าพอง");
        } else if (src.isOf(DamageTypes.IN_FIRE)) {
            hurt(p, leg(), BURN, 2); say(p, "โดนไฟลวกขา");
        } else if (src.isOf(DamageTypes.ON_FIRE)) {
            hurt(p, any(), BURN, 1); say(p, "ไฟติดตัว!");
        } else if (src.isOf(DamageTypes.LIGHTNING_BOLT)) {
            hurt(p, HEAD, BURN, 3); hurt(p, BODY, BURN, 3); say(p, "โดนฟ้าผ่า!"); effect(p, StatusEffects.NAUSEA, 200, 0);
        } else if (src.isOf(DamageTypes.FREEZE)) {
            hurt(p, arm(), FROST, 2); hurt(p, HEAD, FROST, 1); say(p, "หนาวจนผิวแตก");
        } else if (src.isIn(DamageTypeTags.IS_EXPLOSION)) {
            hurt(p, BODY, BURN, lv); hurt(p, HEAD, SCRAPE, lv); hurt(p, arm(), CUT, lv);
            say(p, "โดนแรงระเบิดอัด!"); effect(p, StatusEffects.NAUSEA, 100, 0);
        } else if (src.isOf(DamageTypes.ARROW)) {
            hurt(p, any(), CUT, lv); say(p, "ลูกธนูถาก!");
        } else if (src.isOf(DamageTypes.TRIDENT)) {
            hurt(p, BODY, CUT, lv); say(p, "โดนสามง่ามเฉี่ยว");
        } else if (src.isOf(DamageTypes.THORNS)) {
            hurt(p, arm(), CUT, 1); say(p, "หนามสะท้อนบาดมือ");
        } else if (src.isOf(DamageTypes.STALAGMITE)) {
            hurt(p, leg(), CUT, 3); say(p, "ตกใส่หินแหลม!");
        } else if (src.isOf(DamageTypes.FALLING_STALACTITE)) {
            hurt(p, HEAD, CUT, 2); say(p, "หินย้อยหล่นใส่หัว");
        } else if (src.isOf(DamageTypes.FALLING_ANVIL) || src.isOf(DamageTypes.FALLING_BLOCK)) {
            hurt(p, HEAD, BRUISE, 3); say(p, "ของหล่นใส่หัว!"); effect(p, StatusEffects.NAUSEA, 160, 0);
        } else if (src.isOf(DamageTypes.IN_WALL)) {
            hurt(p, BODY, BRUISE, 1); say(p, "โดนบล็อกทับ");
        } else if (src.isOf(DamageTypes.DROWN)) {
            say(p, "สำลักน้ำ!"); effect(p, StatusEffects.NAUSEA, 80, 0);
        } else if (src.isOf(DamageTypes.WITHER)) {
            hurt(p, any(), BRUISE, 2); say(p, "ผิวช้ำดำจากวิเธอร์");
        } else if (src.isOf(DamageTypes.MAGIC)) {
            hurt(p, BODY, BRUISE, 1); say(p, "โดนเวทจนช้ำ");
        } else if (a instanceof BeeEntity) {
            hurt(p, arm(), BRUISE, 1); say(p, "ผึ้งต่อย บวมเลย");
        } else if (a instanceof ZombieEntity) {
            hurt(p, arm(), CUT, lv); say(p, "ซอมบี้ข่วนแขน");
        } else if (a instanceof SpiderEntity) {
            hurt(p, leg(), CUT, lv); say(p, "แมงมุมกัดขา");
        } else if (a instanceof WolfEntity) {
            hurt(p, leg(), CUT, 2); say(p, "หมาป่ากัด!");
        } else if (a instanceof GoatEntity) {
            hurt(p, BODY, BRUISE, 2); trip(p, 3, "แพะขวิดล้มกลิ้ง!");
        } else if (a instanceof IronGolemEntity) {
            hurt(p, BODY, BRUISE, 3); say(p, "โกเลมฟาดเต็มแรง");
        } else if (a instanceof SlimeEntity) {
            hurt(p, BODY, BRUISE, 1); say(p, "สไลม์กระแทกท้อง");
        } else if (a instanceof PhantomEntity) {
            hurt(p, HEAD, CUT, 2); say(p, "แฟนทอมโฉบข่วนหน้า");
        } else if (a instanceof EndermanEntity) {
            hurt(p, HEAD, BRUISE, 2); say(p, "เอนเดอร์แมนตบหน้า");
        } else if (a instanceof PlayerEntity) {
            hurt(p, any(), a == p ? SCRAPE : BRUISE, lv); say(p, "โดนผู้เล่นอีกคนตี");
        } else if (a != null) {
            hurt(p, any(), lv == 1 ? BRUISE : CUT, lv); say(p, "โดนโจมตีจนมีแผล");
        }
    }

    private static void move(ServerPlayerEntity p) {
        State s = state(p);
        Vec3d now = p.getPos();
        Vec3d d = s.last == null ? Vec3d.ZERO : now.subtract(s.last);
        double speed = d.horizontalLength();
        boolean ground = p.isOnGround();
        boolean active = !p.isCreative() && !p.isSpectator() && !p.hasVehicle() && !p.isFallFlying()
                && !p.getAbilities().flying && !p.isTouchingWater() && speed < 2;
        if (active) {
            BlockState below = p.getWorld().getBlockState(BlockPos.ofFloored(now.x, now.y - 0.2, now.z));
            // Chances are per tick while sprinting
            if (ground && p.isSprinting() && speed > 0.15) {
                if (below.isIn(BlockTags.ICE)) roll(p, s, 80, 2, "ลื่นน้ำแข็งหัวทิ่ม!");
                else if (below.isOf(Blocks.GRAVEL)) roll(p, s, 150, 2, "สะดุดก้อนกรวดล้ม!");
                else if (below.isOf(Blocks.MUD)) roll(p, s, 100, 2, "ลื่นโคลน!");
                else if (below.isOf(Blocks.SOUL_SAND) || below.isOf(Blocks.SOUL_SOIL)) roll(p, s, 100, 1, "เท้าจมทรายวิญญาณ เซเกือบล้ม");
                else if (below.isIn(BlockTags.SAND)) roll(p, s, 250, 1, "สะดุดทราย");
                else if (below.isIn(BlockTags.SNOW)) roll(p, s, 200, 1, "เท้าติดหิมะ");
                else if (below.isIn(BlockTags.LEAVES)) roll(p, s, 100, 1, "ขาเกี่ยวกิ่งไม้");
                else if (below.isIn(BlockTags.STAIRS)) roll(p, s, 100, 3, "สะดุดบันได กลิ้งเลย!");
                else if (p.getWorld().hasRain(p.getBlockPos())) roll(p, s, 150, 2, "พื้นเปียก ลื่นล้ม!");
                else if (p.getWorld().getLightLevel(p.getBlockPos()) < 4) roll(p, s, 200, 2, "มืดมาก สะดุดอะไรไม่รู้!");
                else if (p.getHungerManager().getFoodLevel() <= 8) roll(p, s, 200, 2, "หิวจนขาอ่อน ล้ม!");
                else if (p.getHealth() <= 6) roll(p, s, 200, 1, "บาดเจ็บจนวิ่งเซ");
                else roll(p, s, 600, 1, "สะดุดขาตัวเอง");
            }
            if (ground && !s.wasOnGround && p.isSprinting() && RANDOM.nextInt(40) == 0 && ready(s, "land", 600))
                trip(p, 2, "กระโดดลงพื้นแล้วเสียหลัก!");
            if (!ground && s.lastDy > 0.15 && d.y <= 0.02
                    && !p.getWorld().isSpaceEmpty(p, p.getBoundingBox().offset(0, 0.25, 0)) && ready(s, "head", 100)) {
                hurt(p, HEAD, BRUISE, 1); say(p, "โขกหัวกับเพดาน");
            }
            if (s.wasSprinting && s.lastSpeed > 0.2 && speed < 0.08 && s.last != null) {
                Vec3d look = p.getRotationVector();
                Vec3d ahead = new Vec3d(look.x, 0, look.z).normalize().multiply(0.4);
                if (!p.getWorld().isSpaceEmpty(p, p.getBoundingBox().offset(ahead.x, 0.7, ahead.z)) && ready(s, "wall", 100)) {
                    hurt(p, HEAD, BRUISE, 1); hurt(p, arm(), SCRAPE, 1); say(p, "วิ่งชนกำแพง!");
                }
            }
        }
        s.lastSpeed = speed;
        s.lastDy = d.y;
        s.wasSprinting = p.isSprinting();
        s.wasOnGround = ground;
        s.last = now;
    }

    private static void roll(ServerPlayerEntity p, State s, int odds, int force, String text) {
        if (RANDOM.nextInt(odds) == 0 && ready(s, "trip", 400)) trip(p, force, text);
    }

    private static void tick(MinecraftServer server) {
        ticks++;
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            move(p);
            State s = state(p);
            for (int i = 0; i < SIZE; i++) {
                if (s.level[i] > 0 && --s.heal[i] <= 0) {
                    s.level[i]--;
                    s.heal[i] = 20 * 120;
                }
            }
        }
        if (ticks % 5 != 0) return;
        for (ServerPlayerEntity target : server.getPlayerManager().getPlayerList()) {
            for (ServerPlayerEntity viewer : server.getPlayerManager().getPlayerList()) {
                PacketByteBuf buf = PacketByteBufs.create();
                buf.writeUuid(target.getUuid());
                buf.writeBytes(state(target).level);
                ServerPlayNetworking.send(viewer, SYNC, buf);
            }
        }
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(Injuries::tick);
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayerEntity p) damaged(p, source, amount);
            return true;
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((old, p, alive) -> {
            if (!alive) STATES.remove(p.getUuid());
        });
        AttackBlockCallback.EVENT.register((player, world, hand, pos, dir) -> {
            if (!world.isClient && !player.isCreative() && !player.isSpectator() && player.getMainHandStack().isEmpty()) {
                BlockState b = world.getBlockState(pos);
                if (b.isIn(BlockTags.LOGS) && RANDOM.nextInt(12) == 0) {
                    hurt(player, RARM, SCRAPE, 1); say(player, "ต่อยไม้จนมือถลอก");
                } else if (b.isIn(BlockTags.PICKAXE_MINEABLE) && RANDOM.nextInt(6) == 0) {
                    hurt(player, RARM, BRUISE, 1); say(player, "ต่อยหินจนมือช้ำ");
                }
            }
            return ActionResult.PASS;
        });
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, b, entity) -> {
            if (!player.isCreative() && player.getMainHandStack().isEmpty() && b.getSoundGroup() == BlockSoundGroup.GLASS) {
                hurt(player, RARM, CUT, 2); say(player, "กระจกบาดมือ!");
            }
        });
    }
}
