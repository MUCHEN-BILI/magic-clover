package com.muchen.magicclover.net;

import com.muchen.magicclover.MagicCloverMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.LinkedHashMap;
import java.util.Map;

/** 服务端把玩家当前的覆盖表同步给客户端界面。 */
public record SyncItemFilterPayload(Map<String, Boolean> overrides) implements CustomPacketPayload {
	public static final CustomPacketPayload.Type<SyncItemFilterPayload> TYPE =
			new CustomPacketPayload.Type<>(MagicCloverMod.id("sync_item_filter"));

	public static final StreamCodec<RegistryFriendlyByteBuf, SyncItemFilterPayload> CODEC =
			StreamCodec.of(SyncItemFilterPayload::encode, SyncItemFilterPayload::decode);

	private static void encode(RegistryFriendlyByteBuf buf, SyncItemFilterPayload payload) {
		buf.writeInt(payload.overrides.size());
		payload.overrides.forEach((id, allowed) -> {
			buf.writeUtf(id);
			buf.writeBoolean(allowed);
		});
	}

	private static SyncItemFilterPayload decode(RegistryFriendlyByteBuf buf) {
		int n = buf.readInt();
		Map<String, Boolean> map = new LinkedHashMap<>();
		for (int i = 0; i < n; i++) {
			map.put(buf.readUtf(), buf.readBoolean());
		}
		return new SyncItemFilterPayload(map);
	}

	@Override
	public CustomPacketPayload.Type<SyncItemFilterPayload> type() {
		return TYPE;
	}
}
