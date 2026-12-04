package com.muchen.magicclover.net;

import com.muchen.magicclover.MagicCloverMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** 客户端点击一个物品后，告诉服务端新的允许/剔除状态。 */
public record SetItemFilterPayload(String id, boolean allowed) implements CustomPacketPayload {
	public static final CustomPacketPayload.Type<SetItemFilterPayload> TYPE =
			new CustomPacketPayload.Type<>(MagicCloverMod.id("set_item_filter"));

	public static final StreamCodec<RegistryFriendlyByteBuf, SetItemFilterPayload> CODEC =
			StreamCodec.of((buf, payload) -> {
				buf.writeUtf(payload.id);
				buf.writeBoolean(payload.allowed);
			}, buf -> new SetItemFilterPayload(buf.readUtf(), buf.readBoolean()));

	@Override
	public CustomPacketPayload.Type<SetItemFilterPayload> type() {
		return TYPE;
	}
}
