package com.muchen.magicclover.event;

import com.muchen.magicclover.net.FootstepPingPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 回声草（脚步感知）的服务端核心。
 *
 * <p>右键后获得 30 秒感知。感知期间：
 * <ul>
 *   <li>附近生物移动 → 脚步声源（kind=0），每实体有节流，静步/极慢移动不触发；</li>
 *   <li>附近红石机械方块状态变化 → 方块声源（kind=1），玩家自己破坏/放置的方块被排除。</li>
 * </ul>
 * 声源只发给处于感知状态的玩家，客户端在对应世界坐标画渐隐的声纹图标。
 * </p>
 */
public final class FootstepEchoSystem {
	private FootstepEchoSystem() {}

	/** 感知时长：30 秒 = 600 tick */
	public static final int DURATION_TICKS = 600;
	/** 感知半径（格） */
	private static final double RADIUS = 24.0;

	/** 玩家 → 感知到期游戏刻 */
	private static final Map<UUID, Long> ACTIVE = new HashMap<>();
	/** 实体 → 上次记录的位置（用于位移检测） */
	private static final Map<UUID, Vec3> LAST_POS = new HashMap<>();
	/** 实体 → 累积位移（走满一个步幅才发一次声源） */
	private static final Map<UUID, Double> STEP_DIST = new HashMap<>();
	/** 方块 → 上次发出声源的游戏刻（节流） */
	private static final Map<BlockPos, Long> BLOCK_PING = new HashMap<>();
	/** 玩家 → 自己刚动过的方块位置（排除自主破坏/放置） */
	private static final Map<UUID, BlockPos> PLAYER_ACTION = new HashMap<>();

	private static boolean registered;

	public static void register() {
		if (registered) return;
		registered = true;
		ServerTickEvents.END_WORLD_TICK.register(FootstepEchoSystem::onWorldTick);
	}

	/** 玩家右键激活（或续期）感知。 */
	public static void activate(ServerPlayer player) {
		long until = player.level().getGameTime() + DURATION_TICKS;
		ACTIVE.put(player.getUUID(), until);
	}

	public static boolean isActive(ServerPlayer player) {
		Long until = ACTIVE.get(player.getUUID());
		return until != null && player.level().getGameTime() < until;
	}

	public static int remainingSeconds(ServerPlayer player) {
		Long until = ACTIVE.get(player.getUUID());
		if (until == null) return 0;
		return (int) Math.max(0, (until - player.level().getGameTime()) / 20L);
	}

	/** 玩家手动破坏了方块：记下来，避免误报成声源。 */
	public static void markPlayerBlockAction(ServerPlayer player, BlockPos pos) {
		PLAYER_ACTION.put(player.getUUID(), pos.immutable());
	}

	/** 被 mixin 调用：某个方块状态发生了变化。 */
	public static void onBlockChange(ServerLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
		if (oldState == newState) return;
		if (ACTIVE.isEmpty()) return;
		// 只把「机械类」方块的变化当声源：红石、活塞、门、按钮、拉杆、漏斗、发射器等
		if (!isMechanical(newState) && !isMechanical(oldState)) return;
		long now = level.getGameTime();
		Long last = BLOCK_PING.get(pos);
		if (last != null && now - last < 15L) return; // 同一方块 0.75 秒内只报一次
		for (ServerPlayer player : level.players()) {
			if (!isActive(player)) continue;
			if (player.position().distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) < RADIUS * RADIUS) {
				// 排除玩家自己刚动过的方块
				if (pos.equals(PLAYER_ACTION.get(player.getUUID()))) continue;
				send(player, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 1);
			}
		}
		BLOCK_PING.put(pos.immutable(), now);
	}

	private static boolean isMechanical(BlockState state) {
		String path = net.minecraft.core.registries.BuiltInRegistries.BLOCK
				.getKey(state.getBlock()).getPath();
		return path.contains("redstone") || path.contains("piston") || path.contains("observer")
				|| path.contains("repeater") || path.contains("comparator") || path.contains("note_block")
				|| path.contains("jukebox") || path.contains("button") || path.contains("lever")
				|| path.contains("pressure_plate") || path.contains("door") || path.contains("trapdoor")
				|| path.contains("fence_gate") || path.contains("hopper") || path.contains("dispenser")
				|| path.contains("dropper") || path.contains("bell") || path.contains("target")
				|| path.contains("tripwire") || path.contains("sculk_sensor");
	}

	private static void onWorldTick(ServerLevel level) {
		long now = level.getGameTime();

		// 清理过期感知
		Iterator<Map.Entry<UUID, Long>> it = ACTIVE.entrySet().iterator();
		while (it.hasNext()) {
			if (it.next().getValue() <= now) it.remove();
		}
		// 清理过期节流记录（避免长期游玩内存增长）
		if (now % 200L == 0L) {
			BLOCK_PING.values().removeIf(t -> now - t > 200L);
		}
		if (ACTIVE.isEmpty()) {
			if (!LAST_POS.isEmpty() && now % 20L == 0L) LAST_POS.clear();
			return;
		}

		for (ServerPlayer player : level.players()) {
			if (!isActive(player)) continue;
			Vec3 center = player.position();
			net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
					center.x - RADIUS, center.y - RADIUS, center.z - RADIUS,
					center.x + RADIUS, center.y + RADIUS, center.z + RADIUS);
			for (Entity entity : level.getEntities((Entity) null, box, e -> true)) {
				if (entity == player || entity.isRemoved()) continue;
				// 玩家自己不算声源（玩家自主移动不标记）
				if (entity instanceof ServerPlayer) continue;
				if (entity.position().distanceToSqr(center) > RADIUS * RADIUS) continue;

				Vec3 pos = entity.position();
				Vec3 last = LAST_POS.get(entity.getUUID());
				LAST_POS.put(entity.getUUID(), pos);
				if (last == null) continue;

				double moved = last.distanceTo(pos);
				// 静步/静止不触发
				if (moved < 0.02) continue;
				// 累积位移到一个"步幅"才发一次声源——像真实脚步的节奏，
				// 避免固定节流导致图标出现在实体旧位置（又准又不准的根源）
				double walked = STEP_DIST.getOrDefault(entity.getUUID(), 0.0) + moved;
				if (walked < 1.2) {
					STEP_DIST.put(entity.getUUID(), walked);
					continue;
				}
				STEP_DIST.put(entity.getUUID(), 0.0);
				send(player, last.x, last.y + entity.getBbHeight() * 0.5, last.z, 0);
			}
		}
	}

	private static void send(ServerPlayer player, double x, double y, double z, int kind) {
		ServerPlayNetworking.send(player, new FootstepPingPayload(x, y, z, kind));
	}

	/** 换存档时清状态。 */
	public static void clear() {
		ACTIVE.clear();
		LAST_POS.clear();
		STEP_DIST.clear();
		BLOCK_PING.clear();
		PLAYER_ACTION.clear();
	}
}
