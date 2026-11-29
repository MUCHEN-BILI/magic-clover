package com.muchen.magicclover.event;

import com.muchen.magicclover.util.Msg;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 枯叶草的「高空竞技场」参与型事件。
 *
 * <p>流程：记录玩家原位置 → 在头顶高空搭一座 11×11 平台 → 传送上去 →
 * 60 秒内走到发光终点即免罚，超时/坠落则轻罚 → 拆掉平台并送回原位置。</p>
 *
 * <p>只使用已加载区块附近的空位；平台方块坐标全部记账，结束时逐格清除。</p>
 */
public final class ArenaSystem {
	private ArenaSystem() {}

	private static final int SIZE = 11;
	private static final int SECONDS = 60;
	private static final Set<Relative> NO_RELATIVE = Set.of();

	private record Session(ServerLevel level, UUID playerId, BlockPos home, BlockPos origin,
						   BlockPos goal, List<BlockPos> placed, ItemEntity marker,
						   long deadline, List<MobEffectInstance> suspended) {}

	private static final Map<UUID, Session> SESSIONS = new ConcurrentHashMap<>();
	/** 比赛中掉线时，暂存的负面效果先记账，下次上线再归还。 */
	private static final Map<UUID, List<MobEffectInstance>> PENDING_RESTORE = new ConcurrentHashMap<>();
	private static boolean registered;

	public static void register() {
		if (registered) return;
		registered = true;
		ServerTickEvents.END_WORLD_TICK.register(ArenaSystem::tick);
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> clearAll());
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			UUID id = handler.getPlayer().getUUID();
			List<MobEffectInstance> pending = PENDING_RESTORE.remove(id);
			if (pending != null) {
				restoreEffects(handler.getPlayer(), pending);
				Msg.send(handler.getPlayer(), Component.translatable("msg.magicclover.withered.arena.restored"));
			}
		});
	}

	/** 尝试开启竞技场；找不到空位或玩家已在比赛中则返回 false。 */
	public static boolean tryStart(ServerLevel level, ServerPlayer player) {
		if (SESSIONS.containsKey(player.getUUID())) return false;

		StructureTemplate template = level.getStructureManager()
				.getOrCreate(Identifier.fromNamespaceAndPath("magicclover", "withered_arena"));
		Vec3i size = template.getSize();
		com.muchen.magicclover.MagicCloverMod.LOGGER.info(
				"[Arena] template size={}x{}x{}", size.getX(), size.getY(), size.getZ());

		BlockPos home = player.blockPosition();
		int baseX = home.getX() - size.getX() / 2;
		int baseZ = home.getZ() - size.getZ() / 2;
		int[][] offsets = {{0,0},{24,0},{-24,0},{0,24},{0,-24},{48,0},{-48,0},{0,48},{0,-48}};
		BlockPos origin = null;
		for (int[] off : offsets) {
			int cx = (baseX + off[0]) >> 4;
			int cz = (baseZ + off[1]) >> 4;
			if (!level.hasChunk(cx, cz)) continue;
			origin = findSpace(level, baseX + off[0], baseZ + off[1], home.getY(), size);
			if (origin != null) break;
		}
		if (origin == null) return false;

		// 放置模板：pivot 用模板原点，方块坐标原样对到 origin
		boolean placedOk = template.placeInWorld(level, origin, origin, new StructurePlaceSettings(),
				level.getRandom(), 2);
		com.muchen.magicclover.MagicCloverMod.LOGGER.info(
				"[Arena] placeInWorld={} origin={} spawnY={}", placedOk, origin, origin.getY() + 1);

		// 记录模板放下的所有非空气方块，结束时逐格清除
		List<BlockPos> placed = new ArrayList<>();
		for (int dx = -1; dx <= size.getX(); dx++) {
			for (int dy = 0; dy < size.getY(); dy++) {
				for (int dz = -1; dz <= size.getZ(); dz++) {
					BlockPos p = origin.offset(dx, dy, dz);
					if (!level.getBlockState(p).isAir()) placed.add(p);
				}
			}
		}

		BlockPos goal = new BlockPos(origin.getX() + size.getX() / 2, origin.getY() + 1,
				origin.getZ() + size.getZ() - 2);
		ItemStack markerStack = new ItemStack(Items.SEA_LANTERN);
		markerStack.setCount(1);
		ItemEntity marker = new ItemEntity(level, goal.getX() + 0.5, goal.getY() + 0.9, goal.getZ() + 0.5, markerStack);
		marker.setUnlimitedLifetime();
		marker.setInvulnerable(true);
		level.addFreshEntity(marker);
		EventMarkers.mark(marker, SECONDS);

		List<MobEffectInstance> suspended = suspendDebuffs(player);

		long deadline = level.getGameTime() + SECONDS * 20L;
		SESSIONS.put(player.getUUID(),
				new Session(level, player.getUUID(), home, origin, goal, placed, marker, deadline, suspended));

		// 出生点：玩家在地板的两个铁块处做的标记（模板局部坐标 38, 20~21）
		BlockPos spawn = new BlockPos(origin.getX() + 38, origin.getY() + 1,
				origin.getZ() + 21);
		player.teleportTo(level, spawn.getX() + 0.5, spawn.getY() + 0.05, spawn.getZ() + 0.5,
				NO_RELATIVE, player.getYRot(), player.getXRot(), false);
		Msg.send(player, Component.translatable("msg.magicclover.withered.arena.start", SECONDS));
		if (!suspended.isEmpty()) {
			Msg.send(player, Component.translatable("msg.magicclover.withered.arena.paused", suspended.size()));
		}
		return true;
	}

	/** 从高空往下找一块 11×11×4 的净空。 */
	private static BlockPos findSpace(ServerLevel level, int x, int z, int playerY, Vec3i size) {
		int max = Math.min(level.getMaxY() - size.getY() - 1, 312 - size.getY());
		int min = Math.max(210, playerY + 60);
		if (min > max) min = Math.max(64, max - 8);
		for (int y = max; y >= min; y--) {
			boolean clear = true;
			for (int dx = -1; dx <= size.getX() && clear; dx++) {
				for (int dz = -1; dz <= size.getZ(); dz++) {
					for (int h = 0; h < size.getY(); h++) {
						if (!level.getBlockState(new BlockPos(x + dx, y + h, z + dz)).isAir()) {
							clear = false;
							break;
						}
					}
					if (!clear) break;
				}
			}
			if (clear) return new BlockPos(x, y, z);
		}
		return null;
	}

	private static void tick(ServerLevel level) {
		if (SESSIONS.isEmpty()) return;
		long now = level.getGameTime();
		Iterator<Session> it = SESSIONS.values().iterator();
		while (it.hasNext()) {
			Session s = it.next();
			if (s.level() != level) continue;
			ServerPlayer player = level.getServer().getPlayerList().getPlayer(s.playerId());
			if (player == null) {
				cleanup(s, false, null);
				it.remove();
				continue;
			}
			if (now >= s.deadline() || player.getY() < s.origin().getY() - 12) {
			com.muchen.magicclover.MagicCloverMod.LOGGER.info(
					"[Arena] fail-check now={} deadline={} playerY={} originY={}",
					now, s.deadline(), player.getY(), s.origin().getY());
				cleanup(s, false, player);
				it.remove();
				continue;
			}
			if (player.distanceToSqr(s.goal().getX() + 0.5, s.goal().getY(), s.goal().getZ() + 0.5) < 6.25) {
				cleanup(s, true, player);
				it.remove();
				continue;
			}
			if (now % 10L == 0L) {
				for (int i = 0; i < 8; i++) {
					level.sendParticles(ParticleTypes.END_ROD,
							s.goal().getX() + 0.5, s.goal().getY() + 0.5 + i * 0.6, s.goal().getZ() + 0.5,
							1, 0, 0, 0, 0);
				}
			}
		}
	}

	private static void cleanup(Session s, boolean won, ServerPlayer player) {
		if (s.marker() != null && !s.marker().isRemoved()) {
			s.marker().discard();
		}
		for (BlockPos p : s.placed()) {
			s.level().setBlock(p, Blocks.AIR.defaultBlockState(), 2);
		}
		if (player != null) {
			BlockPos safe = findSafeReturn(s.level(), s.home());
			player.teleportTo(s.level(), safe.getX() + 0.5, safe.getY() + 1.05, safe.getZ() + 0.5,
					NO_RELATIVE, player.getYRot(), player.getXRot(), false);
			restoreEffects(player, s.suspended());
			if (won) {
				Msg.send(player, Component.translatable("msg.magicclover.withered.arena.win"));
			} else {
				MobEffectInstance existing = player.getEffect(MobEffects.WEAKNESS);
				if (existing == null || existing.getDuration() < 30 * 20) {
					player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 30 * 20, 0));
				}
				Msg.send(player, Component.translatable("msg.magicclover.withered.arena.lose"));
			}
		} else if (!s.suspended().isEmpty()) {
			PENDING_RESTORE.put(s.playerId(), List.copyOf(s.suspended()));
		}
	}

	/** 摘掉并复制所有负面效果（含剩余时长），正面效果不动。 */
	private static List<MobEffectInstance> suspendDebuffs(ServerPlayer player) {
		List<MobEffectInstance> saved = new ArrayList<>();
		for (MobEffectInstance effect : new ArrayList<>(player.getActiveEffects())) {
			if (effect.getEffect().value().isBeneficial()) continue;
			saved.add(new MobEffectInstance(effect));
			player.removeEffect(effect.getEffect());
		}
		return saved;
	}

	/** 按暂停前的剩余时长归还效果。 */
	private static void restoreEffects(ServerPlayer player, List<MobEffectInstance> effects) {
		for (MobEffectInstance effect : effects) {
			player.addEffect(new MobEffectInstance(effect));
		}
	}

	/** 回传点：原位置优先，被占则在附近找一格安全落脚点。 */
	private static BlockPos findSafeReturn(ServerLevel level, BlockPos home) {
		for (int dy = 0; dy <= 3; dy++) {
			BlockPos p = home.above(dy);
			if (level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir()
					&& !level.getBlockState(p.below()).isAir()) {
				return p;
			}
		}
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				BlockPos p = home.offset(dx, 1, dz);
				if (level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir()
						&& !level.getBlockState(p.below()).isAir()) {
					return p;
				}
			}
		}
		return home.above(1);
	}

	private static void clearAll() {
		for (Session s : SESSIONS.values()) cleanup(s, false, null);
		SESSIONS.clear();
	}
}
