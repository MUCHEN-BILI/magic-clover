package com.muchen.magicclover.client;

import com.muchen.magicclover.net.FootstepPingPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 回声草的声纹 HUD。
 *
 * <p>每个声源在世界坐标处画一组「波纹圈 + 脚印」图标，约 1.5 秒内渐显渐出，
 * 类似 FPS 里的声音可视化：只提示大致方位，不透视。声源在视野外时，
 * 改为在屏幕边缘显示一个指向箭头，避免玩家错过背后的动静。</p>
 */
public final class EchoOverlay {
	private EchoOverlay() {}

	private record Ping(double x, double y, double z, int kind, long bornMs) {}

	private static final List<Ping> PINGS = new ArrayList<>();
	private static final long LIFETIME_MS = 1500L;

	/** 客户端初始化时调用一次。 */
	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(FootstepPingPayload.TYPE, (payload, context) ->
				context.client().execute(() ->
						PINGS.add(new Ping(payload.x(), payload.y(), payload.z(), payload.kind(),
								System.currentTimeMillis()))));

		HudElementRegistry.attachElementAfter(
				VanillaHudElements.MISC_OVERLAYS,
				Identifier.fromNamespaceAndPath("magicclover", "echo_pings"),
				EchoOverlay::render);
	}

	private static void render(GuiGraphics graphics, DeltaTracker delta) {
		if (PINGS.isEmpty()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || mc.options.hideGui) return;

		long now = System.currentTimeMillis();
		Iterator<Ping> it = PINGS.iterator();
		while (it.hasNext()) {
			Ping p = it.next();
			float age = (now - p.bornMs()) / (float) LIFETIME_MS;
			if (age >= 1.0f) {
				it.remove();
				continue;
			}
			drawPing(graphics, mc, p, age);
		}
	}

	private static void drawPing(GuiGraphics g, Minecraft mc, Ping p, float age) {
		Vec3 camPos = mc.gameRenderer.getMainCamera().position();
		Vector3f rel = new Vector3f(
				(float) (p.x() - camPos.x),
				(float) (p.y() - camPos.y),
				(float) (p.z() - camPos.z));

		Vector3f left = new Vector3f(mc.gameRenderer.getMainCamera().leftVector());
		Vector3f up = new Vector3f(mc.gameRenderer.getMainCamera().upVector());
		Vector3f forward = new Vector3f(mc.gameRenderer.getMainCamera().forwardVector());

		float cx = -rel.dot(left);   // 取负：left 指向屏幕左，屏幕右为正
		float cy = rel.dot(up);
		float cz = rel.dot(forward); // 前方为正

		int sw = g.guiWidth();
		int sh = g.guiHeight();

		// 渐显渐出：0→1 渐入，1→0 渐出
		float alpha = age < 0.25f ? age / 0.25f : (1.0f - age) / 0.75f;
		alpha = Mth.clamp(alpha, 0.0f, 1.0f);

		// 声纹颜色：生物=青蓝，机械=琥珀
		int rgb = p.kind() == 0 ? 0x4DD0E1 : 0xFFB74D;

		if (cz <= 0.1f) {
			// 视野外：屏幕边缘方向箭头
			drawEdgeMarker(g, cx, cy, sw, sh, rgb, alpha);
			return;
		}

		var proj = mc.gameRenderer.getProjectionMatrix(
				mc.getDeltaTracker().getGameTimeDeltaPartialTick(true));
		float aspect = (float) sw / (float) sh;
		float tanHalfFov = 1.0f / proj.m11();
		float ndcX = (cx / cz) / (tanHalfFov * aspect);
		float ndcY = (cy / cz) / tanHalfFov;
		int sx = (int) ((ndcX * 0.5f + 0.5f) * sw);
		int sy = (int) ((1.0f - (ndcY * 0.5f + 0.5f)) * sh);

		// 超出屏幕也走边缘箭头
		if (sx < 8 || sx > sw - 8 || sy < 8 || sy > sh - 8) {
			drawEdgeMarker(g, cx, cy, sw, sh, rgb, alpha);
			return;
		}

		// 波纹圈：三层同心环随时间向外扩散
		int baseA = (int) (alpha * 190);
		for (int ring = 0; ring < 3; ring++) {
			float ringAge = (age * 3.0f - ring * 0.45f);
			if (ringAge < 0f || ringAge > 1f) continue;
			float radius = 4f + ringAge * 20f;
			int ringA = (int) (baseA * (1f - ringAge));
			if (ringA <= 4) continue;
			drawCircle(g, sx, sy, radius, withAlpha(rgb, ringA));
		}

		// 脚印：中心两前一后的小方块，像 CFM 的小脚丫
		int a = withAlpha(rgb, (int) (alpha * 240));
		g.fill(sx - 3, sy - 5, sx + 3, sy - 1, a);   // 前掌
		g.fill(sx - 2, sy, sx + 2, sy + 4, a);       // 后跟
		g.fill(sx - 4, sy - 7, sx - 2, sy - 5, a);   // 趾 1
		g.fill(sx - 1, sy - 8, sx + 1, sy - 6, a);   // 趾 2
		g.fill(sx + 2, sy - 7, sx + 4, sy - 5, a);   // 趾 3
	}

	private static void drawCircle(GuiGraphics g, int cx, int cy, float radius, int color) {
		int steps = Math.max(12, (int) (radius * 2.2f));
		for (int i = 0; i < steps; i++) {
			double theta = (Math.PI * 2.0 * i) / steps;
			int px = cx + (int) Math.round(Math.cos(theta) * radius);
			int py = cy + (int) Math.round(Math.sin(theta) * radius);
			g.fill(px - 1, py - 1, px + 2, py + 2, color);
		}
	}

	/** 视野外时在屏幕边缘画一个指向声源方向的小箭头。 */
	private static void drawEdgeMarker(GuiGraphics g, float cx, float cy,
									   int sw, int sh, int rgb, float alpha) {
		int centerX = sw / 2;
		int centerY = sh / 2;
		float angle = (float) Math.atan2(-cy, -cx); // 屏幕坐标 y 向下

		float margin = 34f;
		float maxX = centerX - margin;
		float maxY = centerY - margin;
		float scale;
		if (maxX <= 0 || maxY <= 0) return;
		float scaleX = Math.abs(Math.cos(angle)) > 1e-4f ? maxX / (float)Math.abs(Math.cos(angle)) : Float.MAX_VALUE;
		float scaleY = Math.abs(Math.sin(angle)) > 1e-4f ? maxY / (float)Math.abs(Math.sin(angle)) : Float.MAX_VALUE;
		scale = Math.min(scaleX, scaleY) * 0.82f;

		int x = centerX + (int) (Math.cos(angle) * scale);
		int y = centerY + (int) (Math.sin(angle) * scale);
		int color = withAlpha(rgb, (int) (alpha * 230));
		// 简单的三角箭头：用三个渐小的横条近似
		g.fill(x - 3, y - 3, x + 4, y - 1, color);
		g.fill(x - 2, y - 1, x + 3, y + 1, color);
		g.fill(x - 1, y + 1, x + 2, y + 3, color);
	}

	private static int withAlpha(int rgb, int alpha) {
		return (alpha << 24) | (rgb & 0xFFFFFF);
	}

	public static void clear() {
		PINGS.clear();
	}
}
