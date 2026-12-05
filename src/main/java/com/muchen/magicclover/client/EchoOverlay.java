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
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 回声草的声纹 HUD（方位罗盘式）。
 *
 * <p>设计参考 FPS 的可视化声音提示（CFM 声纹 / 三角洲行动听障玩家）：
 * <b>只给方位和距离感，不给精确坐标</b>——精度太高会变成透视，破坏信息博弈。
 * 图标浮在屏幕对应方向的罗盘环上，按距离分档调整大小/透明度，约 1.2 秒渐隐。</p>
 */
public final class EchoOverlay {
	private EchoOverlay() {}

	private record Ping(double x, double y, double z, int kind, long bornMs) {}

	private static final List<Ping> PINGS = new ArrayList<>();
	private static final long LIFETIME_MS = 1200L;
	/** 罗盘半径占屏幕短边的比例 */
	private static final float RING_RATIO = 0.20f;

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
			drawPing(graphics, mc, p, age, now);
		}
	}

	private static void drawPing(GuiGraphics g, Minecraft mc, Ping p, float age, long unusedNow) {
		var camera = mc.gameRenderer.getMainCamera();
		Vector3f rel = new Vector3f(
				(float) (p.x() - camera.position().x),
				(float) (p.y() - camera.position().y),
				(float) (p.z() - camera.position().z));

		// 相机坐标系：right / up / forward
		Vector3f left = new Vector3f(camera.leftVector());
		Vector3f up = new Vector3f(camera.upVector());
		Vector3f forward = new Vector3f(camera.forwardVector());
		float right = -rel.dot(left);
		float high = rel.dot(up);
		float ahead = rel.dot(forward);

		// 距离分档：越远越淡越小（FPS 的距离衰减）
		float dist = rel.length();
		float distFactor = Mth.clamp(1.0f - dist / 24.0f, 0.15f, 1.0f);

		// 高度差：楼上/楼下给一个小箭头
		int heightMark = 0;
		if (high > 1.5f) heightMark = 1;
		else if (high < -1.5f) heightMark = -1;

		// 角度：0 = 正前，顺时针为正（屏幕右为正）
		float angle = (float) Math.atan2(right, ahead);
		// 量化到 8 个方位扇区（故意模糊化，不做精确方位）
		final int SECTORS = 8;
		float sectorSize = (float) (Math.PI * 2.0 / SECTORS);
		int sector = Math.round(angle / sectorSize);
		if (sector < 0) sector += SECTORS;
		float quantizedAngle = sector * sectorSize;

		// 渐显渐出
		float alpha = age < 0.2f ? age / 0.2f : (1.0f - age) / 0.8f;
		alpha = Mth.clamp(alpha, 0.0f, 1.0f) * (0.45f + 0.55f * distFactor);

		// 声纹颜色：生物=青蓝，机械=琥珀
		int rgb = p.kind() == 0 ? 0x4DD0E1 : 0xFFB74D;

		int sw = g.guiWidth();
		int sh = g.guiHeight();
		float ringRadius = Math.min(sw, sh) * RING_RATIO;
		int cx = sw / 2;
		int cy = sh / 2;
		int ix = cx + (int) (Math.sin(quantizedAngle) * ringRadius);
		int iy = cy - (int) (Math.cos(quantizedAngle) * ringRadius);
		int a = withAlpha(rgb, (int) (alpha * 230));

		// 脚印图标（大小随距离档位缩放）
		int size = Math.max(2, (int) (3 * (0.5f + 0.5f * distFactor)));
		g.fill(ix - size, iy - size, ix + size, iy - size / 2, a);
		g.fill(ix - size / 2, iy, ix + size / 2, iy + size, a);
		if (size >= 3) {
			g.fill(ix - size - 1, iy - size - 2, ix - size + 1, iy - size, a);
			g.fill(ix - 1, iy - size - 3, ix + 1, iy - size - 1, a);
			g.fill(ix + size, iy - size - 2, ix + size + 2, iy - size, a);
		}

		// 波纹：两圈随时间扩散的弧（只画朝外的一段，像 CFM 的弧形波纹）
		int baseA = (int) (alpha * 150);
		for (int ring = 0; ring < 2; ring++) {
			float ringAge = age * 2.0f - ring * 0.5f;
			if (ringAge < 0f || ringAge > 1f) continue;
			float r = 5f + ringAge * 11f;
			int ringA = (int) (baseA * (1f - ringAge));
			if (ringA <= 4) continue;
			drawArc(g, ix, iy, r, quantizedAngle, withAlpha(rgb, ringA));
		}

		// 高度箭头（楼上/楼下）
		if (heightMark != 0) {
			int hy = iy + (heightMark > 0 ? -size - 9 : size + 4);
			g.fill(ix - 1, hy + (heightMark > 0 ? 2 : 0), ix + 2, hy + (heightMark > 0 ? 4 : 2), a);
			g.fill(ix, hy + (heightMark > 0 ? 0 : 2), ix + 1, hy + (heightMark > 0 ? 2 : 4), a);
		}
	}

	/** 画一段朝向声源外侧的弧（约 100 度），像 FPS 声纹的弧形波纹。 */
	private static void drawArc(GuiGraphics g, int cx, int cy, float radius, float centerAngle, int color) {
		int steps = 16;
		float half = 0.9f;
		for (int i = 0; i <= steps; i++) {
			float fa = centerAngle - half + (2f * half * i) / steps;
			int px = cx + (int) Math.round(Math.sin(fa) * radius);
			int py = cy - (int) Math.round(Math.cos(fa) * radius);
			g.fill(px - 1, py - 1, px + 1, py + 1, color);
		}
	}

	private static int withAlpha(int rgb, int alpha) {
		return (alpha << 24) | (rgb & 0xFFFFFF);
	}

	public static void clear() {
		PINGS.clear();
	}
}
