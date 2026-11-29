package com.muchen.magicclover.event;

import com.muchen.magicclover.MagicCloverMod;
import com.muchen.magicclover.util.LootEngine;
import com.muchen.magicclover.util.Msg;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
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
import java.util.concurrent.ThreadLocalRandom;

/**
 * 枯叶草的高空竞技场。
 *
 * <p>入场锁 3 秒并抽大事件：寻物 / 生物对决。
 * 寻物随机生成目标物品或目标方块；生物对决在西墙一侧刷一波怪。
 * 玩家出界第一次拉回警告，第二次起扣血并拉回。</p>
 */
public final class ArenaSystem {
	private ArenaSystem() {}

	private static final int INTRO_TICKS = 60;
	private static final int HUNT_SECONDS = 30;
	private static final int MOB_SECONDS = 60;
	private static final Set<Relative> NO_RELATIVE = Set.of();
	private static final ThreadLocalRandom RNG = ThreadLocalRandom.current();

	private enum Phase { INTRO, HUNT, MOB }
	private enum EventType { HUNT, MOB }

	private static final class Session {
		final ServerLevel level;
		final UUID playerId;
		final BlockPos home;
		final BlockPos origin;
		final Vec3i size;
		final BlockPos spawn;
		final List<BlockPos> placed;
		final List<MobEffectInstance> suspended;
		Phase phase = Phase.INTRO;
		EventType event;
		long introEnd;
		long deadline;
		int warnings;
		ItemEntity targetItem;
		BlockPos targetBlock;
		Component opponentName;
		int opponentCount;
		long opponentTitleAt;
		final List<Mob> mobs = new ArrayList<>();
		Boolean forceMob;

		Session(ServerLevel level, UUID playerId, BlockPos home, BlockPos origin, Vec3i size,
				BlockPos spawn, List<BlockPos> placed, List<MobEffectInstance> suspended) {
			this.level = level;
			this.playerId = playerId;
			this.home = home;
			this.origin = origin;
			this.size = size;
			this.spawn = spawn;
			this.placed = placed;
			this.suspended = suspended;
		}
	}

	private static final Map<UUID, Session> SESSIONS = new ConcurrentHashMap<>();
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

	public static boolean tryStart(ServerLevel level, ServerPlayer player) {
		return start(level, player, null);
	}

	/** 调试用：强制指定事件。mob=true 生物对决，false 寻物。 */
	public static boolean tryStartForced(ServerLevel level, ServerPlayer player, boolean mob) {
		return start(level, player, mob);
	}

	private static boolean start(ServerLevel level, ServerPlayer player, Boolean forceMob) {
		if (SESSIONS.containsKey(player.getUUID())) return false;

		StructureTemplate template = level.getStructureManager()
				.getOrCreate(Identifier.fromNamespaceAndPath("magicclover", "withered_arena"));
		Vec3i size = template.getSize();
		if (size.getX() <= 0 || size.getY() <= 0 || size.getZ() <= 0) {
			MagicCloverMod.LOGGER.error("[Arena] template has invalid size {}", size);
			return false;
		}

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

		template.placeInWorld(level, origin, origin, new StructurePlaceSettings(),
				level.getRandom(), 2);

		List<BlockPos> placed = new ArrayList<>();
		for (int dx = -1; dx <= size.getX(); dx++) {
			for (int dy = 0; dy < size.getY(); dy++) {
				for (int dz = -1; dz <= size.getZ(); dz++) {
					BlockPos p = origin.offset(dx, dy, dz);
					if (!level.getBlockState(p).isAir()) placed.add(p);
				}
			}
		}

		// 玩家标记的两个铁块：模板局部 X=38、Z=20~21
		BlockPos spawn = new BlockPos(origin.getX() + 38, origin.getY() + 1, origin.getZ() + 21);
		List<MobEffectInstance> suspended = suspendDebuffs(player);
		Session s = new Session(level, player.getUUID(), home, origin, size, spawn, placed, suspended);
		s.forceMob = forceMob;
		s.introEnd = level.getGameTime() + INTRO_TICKS;
		SESSIONS.put(player.getUUID(), s);

		player.teleportTo(level, spawn.getX() + 0.5, spawn.getY() + 0.05, spawn.getZ() + 0.5,
				NO_RELATIVE, player.getYRot(), player.getXRot(), false);
		player.setDeltaMovement(0, 0, 0);
		title(player, "msg.magicclover.withered.arena.intro.title",
				"msg.magicclover.withered.arena.intro.subtitle");
		if (!suspended.isEmpty()) {
			Msg.send(player, Component.translatable("msg.magicclover.withered.arena.paused", suspended.size()));
		}
		return true;
	}

	private static void tick(ServerLevel level) {
		if (SESSIONS.isEmpty()) return;
		long now = level.getGameTime();
		Iterator<Session> it = SESSIONS.values().iterator();
		while (it.hasNext()) {
			Session s = it.next();
			if (s.level != level) continue;
			ServerPlayer player = level.getServer().getPlayerList().getPlayer(s.playerId);
			if (player == null) {
				cleanup(s, false, null, false);
				it.remove();
				continue;
			}
			if (player.isDeadOrDying()) {
				cleanup(s, false, player, true);
				it.remove();
				continue;
			}

			if (s.phase == Phase.INTRO) {
				if (now < s.introEnd) {
					hold(player, s.spawn);
				} else {
					beginEvent(s, player, now);
				}
				continue;
			}

			if (outside(s, player)) {
				handleOutOfBounds(s, player);
				continue;
			}

			if (s.phase == Phase.HUNT) {
				if (huntDone(s)) {
					finish(s, player, true, false);
					it.remove();
				} else if (now >= s.deadline) {
					finish(s, player, false, false);
					it.remove();
				} else if (now % 20L == 0L && s.targetItem != null && s.targetItem.isAlive()) {
					level.sendParticles(ParticleTypes.END_ROD,
							s.targetItem.getX(), s.targetItem.getY() + 0.35, s.targetItem.getZ(),
							2, 0.1, 0.1, 0.1, 0.0);
				}
			} else if (s.phase == Phase.MOB) {
				if (s.opponentTitleAt > 0 && now >= s.opponentTitleAt) {
					s.opponentTitleAt = 0;
					title(player, Component.translatable("msg.magicclover.withered.arena.mob.opponent",
							s.opponentName, s.opponentCount),
							Component.translatable("msg.magicclover.withered.arena.mob.subtitle"));
				}
				if (allMobsDead(s)) {
					finish(s, player, true, false);
					it.remove();
				} else if (now >= s.deadline) {
					finish(s, player, false, false);
					it.remove();
				}
			}
		}
	}

	private static void beginEvent(Session s, ServerPlayer player, long now) {
		boolean peaceful = s.level.getDifficulty() == Difficulty.PEACEFUL;
		boolean hunt = s.forceMob != null ? !s.forceMob : (peaceful || RNG.nextBoolean());
		MagicCloverMod.LOGGER.info("[Arena] draw peaceful={} forced={} hunt={}", peaceful, s.forceMob, hunt);
		if (hunt) {
			s.phase = Phase.HUNT;
			s.event = EventType.HUNT;
			s.deadline = now + HUNT_SECONDS * 20L;
			spawnHuntTarget(s);
			title(player, "msg.magicclover.withered.arena.hunt.title",
					"msg.magicclover.withered.arena.hunt.subtitle");
		} else {
			s.phase = Phase.MOB;
			s.event = EventType.MOB;
			s.deadline = now + MOB_SECONDS * 20L;
			spawnMobs(s, player);
			title(player, "msg.magicclover.withered.arena.mob.title",
					"msg.magicclover.withered.arena.mob.subtitle");
		}
	}

	/** 随机生成目标：一半概率是物品实体，一半是可直接用手打掉的目标方块。 */
	private static void spawnHuntTarget(Session s) {
		List<BlockPos> cells = floorCells(s, 2, s.size.getX() - 3, 2, s.size.getZ() - 3);
		if (cells.isEmpty()) return;
		cells.removeIf(p -> p.distSqr(s.spawn) < 64);
		if (cells.isEmpty()) cells = floorCells(s, 2, s.size.getX() - 3, 2, s.size.getZ() - 3);
		BlockPos floor = cells.get(RNG.nextInt(cells.size()));
		BlockPos target = floor.above();

		if (RNG.nextBoolean()) {
			ItemStack stack = new ItemStack(randomTargetItem());
			ItemEntity item = new ItemEntity(s.level, target.getX() + 0.5, target.getY() + 0.2,
					target.getZ() + 0.5, stack);
			item.setUnlimitedLifetime();
			item.setInvulnerable(true);
			s.level.addFreshEntity(item);
			s.targetItem = item;
			ServerPlayer player = playerOf(s);
			if (player != null) Msg.send(player, Component.translatable("msg.magicclover.withered.arena.hunt.find_item"));
		} else {
			Block block = randomTargetBlock();
			s.level.setBlock(target, block.defaultBlockState(), 2);
			s.placed.add(target);
			s.targetBlock = target;
			ServerPlayer player = playerOf(s);
			if (player != null) Msg.send(player, Component.translatable("msg.magicclover.withered.arena.hunt.find_block"));
		}
	}

	private static ServerPlayer playerOf(Session s) {
		return s.level.getServer().getPlayerList().getPlayer(s.playerId);
	}

	private static boolean huntDone(Session s) {
		if (s.targetItem != null) {
			return !s.targetItem.isAlive() || s.targetItem.isRemoved();
		}
		if (s.targetBlock != null) {
			return s.level.getBlockState(s.targetBlock).isAir();
		}
		return false;
	}

	/** 生物刷在西墙（剑所在的一侧），和玩家隔开一段距离。 */
	private static void spawnMobs(Session s, ServerPlayer player) {
		MobSpec spec = randomMobSpec();
		List<BlockPos> cells = floorCells(s, 2, Math.min(10, s.size.getX() / 2),
				s.size.getZ() / 2 - 8, s.size.getZ() / 2 + 8);
		if (cells.isEmpty()) {
			cells = floorCells(s, 2, s.size.getX() - 3, 2, s.size.getZ() - 3);
		}
		if (cells.isEmpty()) return;

		s.opponentName = spec.type.getDescription();
		s.opponentCount = spec.count;
		s.opponentTitleAt = s.level.getGameTime() + 30L;
		for (int i = 0; i < spec.count; i++) {
			BlockPos pos = cells.get(RNG.nextInt(cells.size())).above();
			Mob mob = spec.type.spawn(s.level, pos, EntitySpawnReason.MOB_SUMMONED);
			if (mob == null) continue;
			mob.setPersistenceRequired();
			mob.setTarget(player);
			if (needsHelmet(spec.type)) {
				mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
			}
			s.mobs.add(mob);
		}
	}

	private static boolean allMobsDead(Session s) {
		for (Mob mob : s.mobs) {
			if (mob != null && mob.isAlive()) return false;
		}
		return !s.mobs.isEmpty();
	}

	private static boolean needsHelmet(EntityType<? extends Mob> type) {
		return type == EntityType.ZOMBIE || type == EntityType.SKELETON || type == EntityType.DROWNED;
	}

	private static MobSpec randomMobSpec() {
		MobSpec[] pool = {
				new MobSpec(EntityType.ZOMBIE, 6),
				new MobSpec(EntityType.HUSK, 5),
				new MobSpec(EntityType.SKELETON, 3),
				new MobSpec(EntityType.STRAY, 3),
				new MobSpec(EntityType.SPIDER, 4),
				new MobSpec(EntityType.DROWNED, 4),
				new MobSpec(EntityType.PILLAGER, 2),
				new MobSpec(EntityType.VINDICATOR, 1),
				new MobSpec(EntityType.WITCH, 1),
				new MobSpec(EntityType.MAGMA_CUBE, 3),
				new MobSpec(EntityType.SLIME, 5),
				new MobSpec(EntityType.SILVERFISH, 6)
		};
		return pool[RNG.nextInt(pool.length)];
	}

	private record MobSpec(EntityType<? extends Mob> type, int count) {}

	private static Item randomTargetItem() {
		Item[] pool = {Items.DIAMOND, Items.EMERALD, Items.GOLD_INGOT,
				Items.AMETHYST_SHARD, Items.ECHO_SHARD};
		return pool[RNG.nextInt(pool.length)];
	}

	private static Block randomTargetBlock() {
		Block[] pool = {Blocks.HAY_BLOCK, Blocks.PUMPKIN, Blocks.SPONGE, Blocks.NOTE_BLOCK};
		return pool[RNG.nextInt(pool.length)];
	}

	/** 平台地板上的合法格子：脚下是实体方块，头顶两格空气，且不是屏障。 */
	private static List<BlockPos> floorCells(Session s, int minX, int maxX, int minZ, int maxZ) {
		List<BlockPos> out = new ArrayList<>();
		for (int dx = minX; dx <= maxX; dx++) {
			for (int dz = minZ; dz <= maxZ; dz++) {
				BlockPos floor = s.origin.offset(dx, 0, dz);
				BlockPos above = floor.above();
				if (s.level.getBlockState(floor).isAir()) continue;
				if (s.level.getBlockState(floor).getBlock() == Blocks.BARRIER) continue;
				if (!s.level.getBlockState(above).isAir()) continue;
				if (!s.level.getBlockState(above.above()).isAir()) continue;
				out.add(floor);
			}
		}
		return out;
	}

	/** 出界：平台四周 + 上方都算，搭方块出去也会被抓回来。 */
	private static boolean outside(Session s, ServerPlayer player) {
		double minX = s.origin.getX() - 0.3;
		double maxX = s.origin.getX() + s.size.getX() - 0.7;
		double minZ = s.origin.getZ() - 0.3;
		double maxZ = s.origin.getZ() + s.size.getZ() - 0.7;
		return player.getX() < minX || player.getX() > maxX
				|| player.getZ() < minZ || player.getZ() > maxZ
				|| player.getY() < s.origin.getY() - 2
				|| player.getY() > s.origin.getY() + s.size.getY() + 6;
	}

	private static void handleOutOfBounds(Session s, ServerPlayer player) {
		s.warnings++;
		if (s.warnings == 1) {
			Msg.send(player, Component.translatable("msg.magicclover.withered.arena.oob.warn"));
		} else {
			float damage = Math.min(8.0f, Math.max(0.0f, player.getHealth() - 2.0f));
			if (damage > 0.0f) player.hurt(player.damageSources().generic(), damage);
			Msg.send(player, Component.translatable("msg.magicclover.withered.arena.oob.damage",
					(int) (damage / 2.0f)));
		}
		player.teleportTo(s.level, s.spawn.getX() + 0.5, s.spawn.getY() + 0.05, s.spawn.getZ() + 0.5,
				NO_RELATIVE, player.getYRot(), player.getXRot(), false);
		player.setDeltaMovement(0, 0, 0);
	}

	private static void hold(ServerPlayer player, BlockPos spawn) {
		if (player.distanceToSqr(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5) > 1.0) {
			player.teleportTo((ServerLevel) player.level(), spawn.getX() + 0.5, spawn.getY() + 0.05,
					spawn.getZ() + 0.5, NO_RELATIVE, player.getYRot(), player.getXRot(), false);
		}
		player.setDeltaMovement(0, 0, 0);
	}

	private static void finish(Session s, ServerPlayer player, boolean won, boolean dead) {
		cleanup(s, won, player, dead);
	}

	private static void cleanup(Session s, boolean won, ServerPlayer player, boolean dead) {
		if (s.targetItem != null && !s.targetItem.isRemoved()) s.targetItem.discard();
		for (Mob mob : s.mobs) {
			if (mob != null) mob.discard();
		}
		for (BlockPos p : s.placed) {
			s.level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
		}
		if (player == null) {
			if (!s.suspended.isEmpty()) PENDING_RESTORE.put(s.playerId, List.copyOf(s.suspended));
			return;
		}
		if (!dead) {
			BlockPos safe = findSafeReturn(s.level, s.home);
			player.teleportTo(s.level, safe.getX() + 0.5, safe.getY() + 1.05, safe.getZ() + 0.5,
					NO_RELATIVE, player.getYRot(), player.getXRot(), false);
			restoreEffects(player, s.suspended);
			if (won) {
				if (s.event == EventType.MOB) {
					int n = 1 + RNG.nextInt(3);
					LootEngine.giveOrStore(s.level, player, new ItemStack(Items.EMERALD, n));
					Msg.send(player, Component.translatable("msg.magicclover.withered.arena.win.mob", n));
				} else {
					Msg.send(player, Component.translatable("msg.magicclover.withered.arena.win.hunt"));
				}
			} else {
				MobEffectInstance existing = player.getEffect(MobEffects.WEAKNESS);
				if (existing == null || existing.getDuration() < 30 * 20) {
					player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 30 * 20, 0));
				}
				Msg.send(player, Component.translatable("msg.magicclover.withered.arena.lose"));
			}
		}
	}

	private static void title(ServerPlayer player, String titleKey, String subtitleKey) {
		title(player, Component.translatable(titleKey), Component.translatable(subtitleKey));
	}

	private static void title(ServerPlayer player, Component title, Component subtitle) {
		player.connection.send(new ClientboundSetTitlesAnimationPacket(6, 40, 10));
		player.connection.send(new ClientboundSetTitleTextPacket(title));
		if (subtitle != null) {
			player.connection.send(new ClientboundSetSubtitleTextPacket(subtitle));
		}
	}

	private static List<MobEffectInstance> suspendDebuffs(ServerPlayer player) {
		List<MobEffectInstance> saved = new ArrayList<>();
		for (MobEffectInstance effect : new ArrayList<>(player.getActiveEffects())) {
			if (effect.getEffect().value().isBeneficial()) continue;
			saved.add(new MobEffectInstance(effect));
			player.removeEffect(effect.getEffect());
		}
		return saved;
	}

	private static void restoreEffects(ServerPlayer player, List<MobEffectInstance> effects) {
		for (MobEffectInstance effect : effects) {
			player.addEffect(new MobEffectInstance(effect));
		}
	}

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

	private static BlockPos findSafeReturn(ServerLevel level, BlockPos home) {
		for (int dy = 0; dy <= 3; dy++) {
			BlockPos p = home.above(dy);
			if (level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir()
					&& !level.getBlockState(p.below()).isAir()) return p;
		}
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				BlockPos p = home.offset(dx, 1, dz);
				if (level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir()
						&& !level.getBlockState(p.below()).isAir()) return p;
			}
		}
		return home.above(1);
	}

	private static void clearAll() {
		for (Session s : SESSIONS.values()) cleanup(s, false, null, false);
		SESSIONS.clear();
	}
}
