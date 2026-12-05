package com.muchen.magicclover.mixin;

import com.muchen.magicclover.event.FootstepEchoSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 拦截方块状态变化，喂给回声草的「机械声源」检测。
 *
 * <p>{@code Level.setBlock(pos, state, flags, recursion)} 是所有方块改动的核心实现，
 * 3 参数版本会转发到这里。只在服务端生效，且先读旧状态再通知。</p>
 */
@Mixin(Level.class)
public abstract class LevelBlockChangeMixin {
	@Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
			at = @At("HEAD"))
	private void onSetBlock(BlockPos pos, BlockState state, int flags, int recursion,
							CallbackInfoReturnable<Boolean> cir) {
		Level self = (Level) (Object) this;
		if (self.isClientSide()) return;
		BlockState old = self.getBlockState(pos);
		if (old == state) return;
		FootstepEchoSystem.onBlockChange((ServerLevel) self, pos, old, state);
	}
}
