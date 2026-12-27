package com.qisheng.chess.tileentity;

import com.qisheng.chess.QishengChess;
import com.qisheng.chess.block.ModBlocks;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntityType;

/**
 * TileEntity 注册中心（1.20.1 原生 {@link Registry}）。
 *
 * <p>v0.4 起所有棋盘方块共享同一个 {@link CChessTileEntity} 类型 —— 通过
 * {@link BlockEntityType.Builder#of(java.util.function.BiFunction, net.minecraft.world.level.block.Block...)}
 * 的可变参数列表把全部方块都绑到一个 BlockEntityType 上,这样:
 * <ul>
 *   <li>存档/区块数据不会因为多了一种棋盘方块就 fragment;</li>
 *   <li>诊断命令只需检查一个 tile entity 类型;</li>
 *   <li>棋种信息来自 {@link CChessTileEntity#ensureSession(String)} 而不是
 *       BlockEntityType,所以同一个 tile entity 在 cchess / gomoku / go9 / go19
 *       四种方块上都能正常工作。</li>
 * </ul>
 *
 * <p><b>v0.4.22 起不再依赖 Architectury</b>:直接用 vanilla
 * {@link Registry#register} 注册。
 */
public final class ModBlockEntities {
    private ModBlockEntities() {}

    public static BlockEntityType<CChessTileEntity> CCHESS;

    /** 必须在 {@link ModBlocks#register()} 之后调用。 */
    public static void register() {
        CCHESS = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
                new ResourceLocation(QishengChess.MOD_ID, "cchess"),
                BlockEntityType.Builder.of(CChessTileEntity::new,
                        ModBlocks.CCHESS,
                        ModBlocks.GOMOKU,
                        ModBlocks.GO9,
                        ModBlocks.GO19).build(null));
    }
}
