package com.qisheng.chess.network;

import com.qisheng.chess.client.CChessBoardScreen;
import com.qisheng.chess.engine.BoardRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;

import java.util.UUID;

/**
 * S2C: 服务端告诉客户端打开棋盘 GUI。
 *
 * <p>协议 (字段顺序固定,客户端与服务端必须保持一致):
 * <ol>
 *   <li>{@code pos}            (BlockPos, 8 bytes)</li>
 *   <li>{@code self}           (UUID, 16 bytes)</li>
 *   <li>{@code fen}            (UTF-8 string)</li>
 *   <li>{@code variantId}      (UTF-8 string) — right after FEN, so the
 *       bitmap-size resolver can see it before the optional legal-dests
 *       bitmap. One of {@code "xiangqi"}, {@code "international"},
 *       {@code "gomoku"}, {@code "go9"}, {@code "go19"}.</li>
 *   <li>{@code sdPlayer}       (byte, 0 = 红方回合,1 = 黑方)</li>
 *   <li>{@code stateOrd}       (byte, 0 = WAITING 1 = PLAYING 2 = FINISHED)</li>
 *   <li>{@code selectPoint}    (short, -1 表示未选子)</li>
 *   <li>{@code myRole}         (byte, -1 = 旁观,0 = 红,1 = 黑)</li>
 *   <li>{@code hasDests}       (boolean) — 仅当服务端下发了合法落点位图时为 1</li>
 *   <li>可选: 合法落点位图,长度按 variantId 解析(同
 *       {@link ChessSyncS2CPacket})</li>
 *   <li>{@code lastMoveSource} (short, -1 表示无)</li>
 *   <li>{@code lastMoveDest}   (short, -1 表示无)</li>
 *   <li>{@code flipped}        (boolean) — 棋盘 BlockState.facing==SOUTH
 *       时为 1,客户端在 {@code viewerIsBlack} 之上再翻 180°,让红方显示在上方</li>
 * </ol>
 *
 * <p>客户端收到后,必须通过 {@link Minecraft#execute(Runnable)} 把
 * {@code setScreen} 派发到渲染线程执行。Fabric 的 S2C 接收回调跑在
 * 网络线程(Netty Local Client IO),直接调 setScreen 会触发
 * "Rendersystem called from wrong thread" 异常 + fabric-screen-api-v1
 * "screen has not been correctly initialised" 崩溃。
 */
public class ChessOpenScreenS2CPacket {

    public static void receive(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        UUID self = buf.readUUID();
        String fen = buf.readUtf();
        String variantId = buf.readUtf();
        int sdPlayer = buf.readByte();
        int stateOrd = buf.readByte();
        int selectPoint = buf.readShort();
        int myRole = buf.readByte();   // -1=spec, 0=red, 1=black
        boolean hasDests = buf.readBoolean();
        boolean[] legalDests = hasDests
                ? LegalDestsBitmap.read(buf, totalSquaresFor(variantId))
                : null;
        int lastSrc = buf.readShort();
        int lastDst = buf.readShort();
        boolean flipped = buf.readBoolean();

        var mc = Minecraft.getInstance();
        if (mc.player == null) return;

        // Marshal setScreen() onto the render thread. Both execute() and
        // send() enqueue to the render-thread task queue; execute() is the
        // post-1.19.4 preferred name (send() is an alias).
        mc.execute(() -> mc.setScreen(
                new CChessBoardScreen(pos, self, fen, variantId, sdPlayer, stateOrd, selectPoint, myRole,
                        legalDests, lastSrc, lastDst, flipped)));
    }

    /**
     * Resolve variantId → bitmap size via the engine registry. We must use the
     * server's exact {@link com.qisheng.chess.engine.BoardVariant#totalSquares()}
     * so the bitmap read lines up with what was written. A hardcoded switch that
     * only knows xiangqi/international causes every other variant to desync the
     * byte stream — the receive handler then throws before {@code mc.setScreen}
     * is called, which is exactly why the GUI failed to open on gomoku/go9/go19.
     */
    private static int totalSquaresFor(String variantId) {
        return BoardRegistry.getByIdOrDefault(variantId).totalSquares();
    }
}