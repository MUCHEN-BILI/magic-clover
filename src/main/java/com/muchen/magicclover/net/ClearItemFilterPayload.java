package com.muchen.magicclover.net;

import com.muchen.magicclover.MagicCloverMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** 客户端点「恢复推荐」：清空该玩家的覆盖表，回到智能默认。 */
public record ClearItemFilterPayload() implements CustomPacketPayload {
	public static final CustomPacketPayload.Type<ClearItemFilterPayload> TYPE =
			new CustomPacketPayload.Type<>(MagicCloverMod.id("clear_item_filter"));

	public static final StreamCodec<RegistryFriendlyByteBuf, ClearItemFilterPayload> CODEC =
			StreamCodec.unit(new ClearItemFilterPayload());

	@Override
	public CustomPacketPayload.Type<ClearItemFilterPayload> type() {
		return TYPE;
	}
}
