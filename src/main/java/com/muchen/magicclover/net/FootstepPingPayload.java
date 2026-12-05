package com.muchen.magicclover.net;

import com.muchen.magicclover.MagicCloverMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * 服务端 → 客户端：一个被感知到的「声源」。
 *
 * <p>kind：0 = 生物脚步，1 = 机械方块变化（红石/活塞/门等）。</p>
 */
public record FootstepPingPayload(double x, double y, double z, int kind) implements CustomPacketPayload {
	public static final CustomPacketPayload.Type<FootstepPingPayload> TYPE =
			new CustomPacketPayload.Type<>(MagicCloverMod.id("footstep_ping"));

	public static final StreamCodec<RegistryFriendlyByteBuf, FootstepPingPayload> CODEC =
			StreamCodec.composite(
					ByteBufCodecs.DOUBLE, FootstepPingPayload::x,
					ByteBufCodecs.DOUBLE, FootstepPingPayload::y,
					ByteBufCodecs.DOUBLE, FootstepPingPayload::z,
					ByteBufCodecs.INT, FootstepPingPayload::kind,
					FootstepPingPayload::new);

	@Override
	public CustomPacketPayload.Type<FootstepPingPayload> type() {
		return TYPE;
	}
}
