package com.muchen.magicclover.event;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 幽匿音波：复刻监守者 sonic boom 的粒子与音效，玩家版不穿墙、不破坏方块。 */
public final class SonicWaveSystem {
	private SonicWaveSystem() {}

	private static final class Pending {
		final ServerLevel level;
		final UUID playerId;
		final Vec3 origin;
		final Vec3 dir;
		final double range;
		final float damage;
		final double hitRadius;
		final int effectTicks;
		final long releaseTick;

		Pending(ServerLevel level, UUID playerId, Vec3 origin, Vec3 dir,
				double range, float damage, double hitRadius, int effectTicks, long releaseTick) {
			this.level = level;
			this.playerId = playerId;
			this.origin = origin;
			this.dir = dir;
			this.range = range;
			this.damage = damage;
			this.hitRadius = hitRadius;
			this.effectTicks = effectTicks;
			this.releaseTick = releaseTick;
		}
	}

	private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();
	private static boolean registered;

	public static void register() {
		if (registered) return;
		registered = true;
		ServerTickEvents.END_WORLD_TICK.register(SonicWaveSystem::tick);
	}

	/** 蓄力 8 tick：先播监守者充能音与幽匿粒子，随后释放音波。 */
	public static void cast(ServerLevel level, ServerPlayer player, boolean boosted) {
		Vec3 origin = player.getEyePosition();
		Vec3 dir = player.getLookAngle();
		level.playSound(null, player.blockPosition(), SoundEvents.WARDEN_SONIC_CHARGE,
				SoundSource.PLAYERS, 1.6f, 1.0f);
		level.sendParticles(ParticleTypes.SCULK_SOUL,
				origin.x, origin.y, origin.z, 16, 0.45, 0.55, 0.45, 0.03);
		PENDING.put(player.getUUID(), new Pending(level, player.getUUID(), origin, dir,
				boosted ? 26.0 : 18.0, boosted ? 24.0f : 16.0f, boosted ? 3.5 : 2.5,
				boosted ? 100 : 60, level.getGameTime() + 8L));
	}

	private static void tick(ServerLevel level) {
		if (PENDING.isEmpty()) return;
		long now = level.getGameTime();
		Iterator<Pending> it = PENDING.values().iterator();
		while (it.hasNext()) {
			Pending p = it.next();
			if (p.level != level) continue;
			if (now < p.releaseTick) continue;
			fire(p);
			it.remove();
		}
	}

	private static void fire(Pending p) {
		ServerLevel level = p.level;
		ServerPlayer player = level.getServer().getPlayerList().getPlayer(p.playerId);

		// 直线逐格生成原版 SONIC_BOOM 粒子，遇实心方块即停（不穿透墙）
		double wallDist = p.range;
		for (double d = 1.0; d <= p.range; d += 0.5) {
			Vec3 point = p.origin.add(p.dir.scale(d));
			BlockPos bp = BlockPos.containing(point);
			if (!level.getBlockState(bp).isAir()) {
				wallDist = d;
				break;
			}
		}
		for (int i = 1; i <= (int) Math.floor(wallDist); i++) {
			Vec3 point = p.origin.add(p.dir.scale(i));
			level.sendParticles(ParticleTypes.SONIC_BOOM, point.x, point.y, point.z, 1, 0, 0, 0, 0);
		}
		level.playSound(null, BlockPos.containing(p.origin), SoundEvents.WARDEN_SONIC_BOOM,
				SoundSource.PLAYERS, 3.0f, 1.0f);
		// 兜底：监守者音效若被资源包/音量设置吞掉，再补一发高频的末影人传送音
		level.playSound(null, BlockPos.containing(p.origin), SoundEvents.ENDERMAN_TELEPORT,
				SoundSource.PLAYERS, 0.7f, 1.2f);

		if (player == null) return;

		double r = wallDist + p.hitRadius + 1.0;
		AABB box = new AABB(p.origin.x - r, p.origin.y - r, p.origin.z - r,
				p.origin.x + r, p.origin.y + r, p.origin.z + r);
		Set<UUID> hit = new HashSet<>();
		for (Entity e : level.getEntities(player, box,
				ent -> ent instanceof LivingEntity && ent != player)) {
			if (!(e instanceof LivingEntity living)) continue;
			Vec3 center = e.getBoundingBox().getCenter();
			Vec3 to = center.subtract(p.origin);
			double t = to.dot(p.dir);
			if (t < 0.0 || t > wallDist) continue;
			Vec3 closest = p.origin.add(p.dir.scale(t));
			if (center.subtract(closest).length() > p.hitRadius) continue;
			if (!hit.add(e.getUUID())) continue;

			if (living.hurtServer(level, level.damageSources().sonicBoom(player), p.damage)) {
				living.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, p.effectTicks, 0));
				living.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, p.effectTicks, 1));
				living.push(p.dir.x * 0.8, 0.25, p.dir.z * 0.8);
			}
		}
	}
}
