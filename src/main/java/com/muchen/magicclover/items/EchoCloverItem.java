package com.muchen.magicclover.items;

import com.muchen.magicclover.event.FootstepEchoSystem;
import com.muchen.magicclover.util.Fx;
import com.muchen.magicclover.util.Msg;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import java.util.function.Consumer;

/**
 * 回声幸运草（脚步感知）：右键后 30 秒内把周围的脚步与机械动静
 * 以声纹图标的形式标记在世界坐标上。与原版唱片机同源的视觉语言。
 */
public class EchoCloverItem extends SkillCloverItem {
	public EchoCloverItem(Properties properties) {
		super(properties, 0.08f, 40); // 消耗少量饥饿，2 秒冷却
	}

	@Override
	protected boolean consumeBoost(net.minecraft.world.entity.player.Player player) {
		return false; // 不需要额外强化材料
	}

	@Override
	protected void cast(ServerLevel level, ServerPlayer player, boolean boosted) {
		FootstepEchoSystem.activate(player);
		// 激活反馈：音符粒子环绕 + 提示
		Fx.burst(level, player, ParticleTypes.NOTE, 12);
		Msg.send(player, Component.translatable("msg.magicclover.echo.activated",
				FootstepEchoSystem.DURATION_TICKS / 20));
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context,
								TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
		super.appendHoverText(stack, context, display, tooltip, flag);
		tooltip.accept(Component.translatable("tooltip.magicclover.echo.usage"));
		tooltip.accept(Component.translatable("tooltip.magicclover.echo.filter"));
	}
}
