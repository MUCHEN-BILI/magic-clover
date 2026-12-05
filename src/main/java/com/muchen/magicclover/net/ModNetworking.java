package com.muchen.magicclover.net;

import com.muchen.magicclover.data.ModItemFilterData;
import com.muchen.magicclover.pouch.PouchOpener;
import com.muchen.magicclover.util.ItemFilterOpener;
import com.muchen.magicclover.util.LootEngine;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerLevel;

/** 网络包注册（双端都要跑这一段，客户端才能收到类型定义）。 */
public final class ModNetworking {
	private ModNetworking() {}

	public static void registerPayloads() {
		PayloadTypeRegistry.playC2S().register(OpenPouchPayload.TYPE, OpenPouchPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(FootstepPingPayload.TYPE, FootstepPingPayload.CODEC);

		PayloadTypeRegistry.playC2S().register(OpenItemFilterPayload.TYPE, OpenItemFilterPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(SyncItemFilterPayload.TYPE, SyncItemFilterPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(SetItemFilterPayload.TYPE, SetItemFilterPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(ClearItemFilterPayload.TYPE, ClearItemFilterPayload.CODEC);
	}

	public static void registerServerReceivers() {
		ServerPlayNetworking.registerGlobalReceiver(OpenPouchPayload.TYPE, (payload, context) -> {
			var player = context.player();
			var server = player.level().getServer();
			if (server != null) server.execute(() -> PouchOpener.open(player));
		});

		ServerPlayNetworking.registerGlobalReceiver(OpenItemFilterPayload.TYPE, (payload, context) -> {
			var player = context.player();
			var server = player.level().getServer();
			if (server != null) server.execute(() -> ItemFilterOpener.open(player));
		});

		ServerPlayNetworking.registerGlobalReceiver(SetItemFilterPayload.TYPE, (payload, context) -> {
			var player = context.player();
			var server = player.level().getServer();
			if (server == null) return;
			server.execute(() -> {
				ModItemFilterData.get((ServerLevel) player.level())
						.setOverride(player.getUUID(), payload.id(), payload.allowed());
				LootEngine.invalidateModCache();
			});
		});

		ServerPlayNetworking.registerGlobalReceiver(ClearItemFilterPayload.TYPE, (payload, context) -> {
			var player = context.player();
			var server = player.level().getServer();
			if (server == null) return;
			server.execute(() -> {
				ModItemFilterData.get((ServerLevel) player.level()).clear(player.getUUID());
				LootEngine.invalidateModCache();
				ItemFilterOpener.open(player);
			});
		});
	}
}
