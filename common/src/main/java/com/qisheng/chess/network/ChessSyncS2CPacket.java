package com.qisheng.chess.network;

import com.qisheng.chess.client.CChessBoardScreen;
import com.qisheng.chess.engine.BoardRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;

/**
 * S2C 棋盘状态同步(服务端广播给两个玩家 + 旁观者)
 *
 * <p>协议 (字段顺序固定,客户端与服务端必须保持一致):
 * <ol>
 *   <li>{@code pos}            (BlockPos, 8 bytes)</li>
 *   <li>{@code fen}            (UTF-8 string)</li>
 *   <li>{@code variantId}      (UTF-8 string) — right after FEN, so the
 *       bitmap-size resolver can see it before reading the optional
 *       legal-dests bitmap. One of {@code "xiangqi"}, {@code "international"},
 *       {@code "gomoku"}, {@code "go9"}, {@code "go19"}.</li>
 *   <li>{@code sdPlayer}       (byte, 0 = 红方回合,1 = 黑方)</li>
 *   <li>{@code stateOrd}       (byte, 0 = WAITING 1 = PLAYING 2 = FINISHED)</li>
 *   <li>{@code selectPoint}    (short, -1 表示未选子)</li>
 *   <li>{@code hasDests}       (boolean) — 仅当 selectedSq 为 sdPlayer
 *       自方棋子且对局未结束时,服务端才会跟一段位图</li>
 *   <li>可选: 合法落点位图 (低位先行;xiangqi = 32 bytes, international = 8,
 *       gomoku = 29, go9 = 11, go19 = 45). 长度由 variantId 解析后从
 *       {@link com.qisheng.chess.engine.BoardVariant#totalSquares()} 得到</li>
 *   <li>{@code lastMoveSource} (short, -1 表示无)</li>
 *   <li>{@code lastMoveDest}   (short, -1 表示无)</li>
 * </ol>
 *
 * <p>变种在 FEN 之后立即出现这一点是历史决定:旧版 v0.6/v0.3.1 客户端没有
 * variantId 字段,新客户端兼容它们时应当在读到 FEN 之后遇到 EOFException /
 * 截断 — 旧字段根本不会再有 variantId 二进制表示。具体兼容契约在
 * {@code GameBroadcaster.broadcastSync} 的注释里。
 *
 * <p>客户端收到后:
 * <ul>
 *   <li>if a {@link CChessBoardScreen} is currently up, call
 *       {@code applySync} to refresh it</li>
 * </ul>
 *
 * <p>All UI-side updates must run on the render thread, so we marshal
 * through {@link Minecraft#execute(Runnable)}.
 */
public class ChessSyncS2CPacket {

    public static void receive(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        String fen = buf.readUtf();
        String variantId = buf.readUtf();
        int sdPlayer = buf.readByte();
        int stateOrd = buf.readByte();
        int selectPoint = buf.readShort();
        boolean hasDests = buf.readBoolean();
        boolean[] legalDests = hasDests
                ? LegalDestsBitmap.read(buf, totalSquaresFor(variantId))
                : null;
        int lastSrc = buf.readShort();
        int lastDst = buf.readShort();

        var mc = Minecraft.getInstance();
        if (mc.level != null) {
            mc.execute(() -> {

                if (mc.screen instanceof CChessBoardScreen screen) {
                    screen.applySync(fen, sdPlayer, stateOrd, selectPoint, legalDests, lastSrc, lastDst, variantId);
                }
            });
        }
    }

    /**
     * Resolve variantId → bitmap size via the engine registry. We must use the
     * server's exact {@link com.qisheng.chess.engine.BoardVariant#totalSquares()}
     * so the bitmap read lines up with what was written. A hardcoded switch that
     * only knows xiangqi/international causes every other variant to desync the
     * byte stream — sync then throws and {@code applySync} is never called.
     */
    private static int totalSquaresFor(String variantId) {
        return BoardRegistry.getByIdOrDefault(variantId).totalSquares();
    }
}