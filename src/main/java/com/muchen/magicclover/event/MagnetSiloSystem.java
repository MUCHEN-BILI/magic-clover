package com.muchen.magicclover.event;

import com.muchen.magicclover.util.Fx;
import com.muchen.magicclover.util.LootEngine;
import com.muchen.magicclover.util.Msg;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 磁力仓：把附近掉落物和经验球收进临时“仓”，结束时统一入包。 */
public final class MagnetSiloSystem {
	private MagnetSiloSystem() {}

	private static final class Session {
		final ServerLevel level;
		final UUID playerId;
		long deadline;
		final double radius;
		final List<ItemStack> stored = new ArrayList<>();
		int xp;
		BlockPos lastPos;

		Session(ServerLevel level, UUID playerId, long deadline, double radius, BlockPos lastPos) {
			this.level = level;
			this.playerId = playerId;
			this.deadline = deadline;
			this.radius = radius;
			this.lastPos = lastPos;
		}
	}

	private static final Map<UUID, Session> SESSIONS = new ConcurrentHashMap<>();
	private static boolean registered;

	public static void register() {
		if (registered) return;
		registered = true;
		ServerTickEvents.END_WORLD_TICK.register(MagnetSiloSystem::tick);
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> clearAll());
	}

	public static void start(ServerLevel level, ServerPlayer player, int seconds, double radius) {
		Session old = SESSIONS.remove(player.getUUID());
		if (old != null) flush(old, player, player.blockPosition());
		SESSIONS.put(player.getUUID(), new Session(level, player.getUUID(),
				level.getGameTime() + seconds * 20L, radius, player.blockPosition()));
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
				dropAll(s, s.lastPos);
				it.remove();
				continue;
			}

			s.lastPos = player.blockPosition();
			double r = s.radius;
			AABB box = new AABB(player.getX() - r, player.getY() - r, player.getZ() - r,
					player.getX() + r, player.getY() + r + 4, player.getZ() + r);
			for (Entity e : level.getEntities(player, box,
					ent -> ent instanceof ItemEntity || ent instanceof ExperienceOrb)) {
				if (e instanceof ItemEntity item) {
					Entity owner = item.getOwner();
					if (owner instanceof Player other && other != player) continue;
					s.stored.add(item.getItem().copy());
					item.discard();
				} else if (e instanceof ExperienceOrb orb) {
					s.xp += orb.getValue();
					orb.discard();
				}
			}

			if (now % 10L == 0L) {
				level.sendParticles(ParticleTypes.END_ROD,
						player.getX(), player.getY() + 0.5, player.getZ(),
						3, 0.25, 0.35, 0.25, 0.02);
			}

			if (now >= s.deadline) {
				flush(s, player, player.blockPosition());
				it.remove();
			}
		}
	}

	private static void flush(Session s, ServerPlayer player, BlockPos pos) {
		for (ItemStack stack : s.stored) {
			LootEngine.giveOrStore(s.level, player, stack);
		}
		if (s.xp > 0) player.giveExperiencePoints(s.xp);
		Msg.send(player, Component.translatable("msg.magicclover.skill.magnet.done",
				s.stored.size(), s.xp));
	}

	private static void dropAll(Session s, BlockPos pos) {
		if (pos == null) return;
		for (ItemStack stack : s.stored) {
			Fx.dropItem(s.level, pos.getX() + 0.5, pos.getY() + 0.6, pos.getZ() + 0.5, stack, 10);
		}
	}

	private static void clearAll() {
		for (Session s : SESSIONS.values()) dropAll(s, s.lastPos);
		SESSIONS.clear();
	}
}
