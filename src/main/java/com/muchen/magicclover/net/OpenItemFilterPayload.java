package com.muchen.magicclover.net;

import com.muchen.magicclover.MagicCloverMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** 客户端按 I 键 / 服务端命令请求打开模组物品剔除界面。 */
public record OpenItemFilterPayload() implements CustomPacketPayload {
	public static final CustomPacketPayload.Type<OpenItemFilterPayload> TYPE =
			new CustomPacketPayload.Type<>(MagicCloverMod.id("open_item_filter"));

	public static final StreamCodec<RegistryFriendlyByteBuf, OpenItemFilterPayload> CODEC =
			StreamCodec.unit(new OpenItemFilterPayload());

	@Override
	public CustomPacketPayload.Type<OpenItemFilterPayload> type() {
		return TYPE;
	}
}
