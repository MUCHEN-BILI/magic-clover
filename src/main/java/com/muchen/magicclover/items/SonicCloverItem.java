package com.muchen.magicclover.items;

import com.muchen.magicclover.event.SonicWaveSystem;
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

/** 幽匿音波：右键蓄力后释放监守者式直线冲击波。 */
public class SonicCloverItem extends SkillCloverItem {
	public SonicCloverItem(Properties properties) {
		super(properties, 4.0f, 30);
	}

	@Override
	protected boolean consumeBoost(Player player) {
		return consumeOne(player, Items.ECHO_SHARD);
	}

	@Override
	protected void cast(ServerLevel level, ServerPlayer player, boolean boosted) {
		SonicWaveSystem.cast(level, player, boosted);
		Msg.send(player, Component.translatable("msg.magicclover.skill.sonic"));
		if (boosted) {
			Msg.send(player, Component.translatable("msg.magicclover.skill.sonic.boost"));
		}
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context,
								TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
		super.appendHoverText(stack, context, display, tooltip, flag);
		tooltip.accept(Component.translatable("tooltip.magicclover.sonic.desc"));
		tooltip.accept(Component.translatable("tooltip.magicclover.sonic.detail"));
	}
}
