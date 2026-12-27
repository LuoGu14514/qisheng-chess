package com.qisheng.chess.block;

import com.qisheng.chess.QishengChess;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;

/**
 * 棋盘方块注册中心（1.20.1 原生 {@link Registry}）。
 *
 * <p>v0.4 新增三个棋盘方块:
 * <ul>
 *   <li>{@code gomoku} — 五子棋(15x15),Stone 色调</li>
 *   <li>{@code go9}    — 围棋 9 路(教学 / 快速对局)</li>
 *   <li>{@code go19}   — 围棋 19 路(标准)</li>
 * </ul>
 *
 * <p>四种棋盘共用同一个 {@code BlockEntityType}(见
 * {@link com.qisheng.chess.tileentity.ModBlockEntities}),棋种在
 * 各方块自己的 {@code getVariantId()} 处决定。
 *
 * <p><b>v0.4.22 起不再依赖 Architectury</b>:直接用 vanilla
 * {@link Registry#register} 注册,避免纯净 1.20.1 Fabric 服务端因未安装
 * Architectury API 而拒绝加载本模组。
 */
public final class ModBlocks {
    private ModBlocks() {}

    public static Block CCHESS;
    public static Block GOMOKU;
    public static Block GO9;
    public static Block GO19;

    /** 按依赖顺序由 {@link com.qisheng.chess.ModRegistry#init()} 调用。 */
    public static void register() {
        CCHESS = register("cchess",
                new CChessBoardBlock(AbstractChessBoardBlock.xiangqiProperties()));
        GOMOKU = register("gomoku",
                new GomokuBoardBlock(AbstractChessBoardBlock.gomokuProperties()));
        GO9 = register("go9",
                new GoBoard9Block(AbstractChessBoardBlock.goProperties()));
        GO19 = register("go19",
                new GoBoard19Block(AbstractChessBoardBlock.goProperties()));
    }

    private static <T extends Block> T register(String id, T block) {
        return Registry.register(BuiltInRegistries.BLOCK,
                new ResourceLocation(QishengChess.MOD_ID, id), block);
    }
}
