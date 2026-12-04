package com.muchen.magicclover.util;

import com.muchen.magicclover.data.ModItemFilterData;
import com.muchen.magicclover.net.SyncItemFilterPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** 把玩家当前的过滤覆盖表同步给客户端，并让客户端打开界面。 */
public final class ItemFilterOpener {
	private ItemFilterOpener() {}

	public static void open(ServerPlayer player) {
		ModItemFilterData data = ModItemFilterData.get((ServerLevel) player.level());
		ServerPlayNetworking.send(player, new SyncItemFilterPayload(data.getOverrides(player.getUUID())));
	}
}
