package com.muchen.magicclover.items;

import com.muchen.magicclover.event.MagnetSiloSystem;
import com.muchen.magicclover.util.Msg;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

/** 磁力仓：右键展开磁力场，把掉落物与经验先收进临时仓，结束统一入包。 */
public class MagnetCloverItem extends SkillCloverItem {
	public MagnetCloverItem(Properties properties) {
		super(properties, 2.0f, 20);
	}

	@Override
	protected boolean consumeBoost(Player player) {
		return consumeOne(player, Items.REDSTONE);
	}

	@Override
	protected void cast(ServerLevel level, ServerPlayer player, boolean boosted) {
		int seconds = boosted ? 35 : 20;
		double radius = boosted ? 40.0 : 24.0;
		MagnetSiloSystem.start(level, player, seconds, radius);
		Msg.send(player, Component.translatable("msg.magicclover.skill.magnet", seconds, (int) radius));
		if (boosted) {
			Msg.send(player, Component.translatable("msg.magicclover.skill.magnet.boost"));
		}
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context,
								TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
		super.appendHoverText(stack, context, display, tooltip, flag);
		tooltip.accept(Component.translatable("tooltip.magicclover.magnet.desc"));
		tooltip.accept(Component.translatable("tooltip.magicclover.magnet.detail"));
	}
}
