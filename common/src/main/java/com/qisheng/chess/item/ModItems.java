package com.qisheng.chess.item;

import com.qisheng.chess.QishengChess;
import com.qisheng.chess.block.ModBlocks;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;

/**
 * 物品注册中心（1.20.1 原生 {@link Registry}）。
 *
 * <p>v0.4 之前只注册了 CCHESS 一个 BlockItem,导致五子棋 / 围棋方块在
 * 创造模式物品栏里看不到,只能 /setblock。v0.4.1 起四个棋盘方块都
 * 注册对应的 BlockItem,玩家拿到的物品直接对应一个棋类。
 *
 * <p>围棋 v0.4.2 起拆成 GO9 + GO19 两个独立 BlockItem (不再用
 * 单个方块 + {@code size} BlockState 切换尺寸),方便玩家直接选尺寸。
 *
 * <p><b>v0.4.22 起不再依赖 Architectury</b>:直接用 vanilla
 * {@link Registry#register} 注册。
 */
public final class ModItems {
    private ModItems() {}

    public static Item CCHESS;
    public static Item GOMOKU;
    public static Item GO9;
    public static Item GO19;

    /** 必须在 {@link ModBlocks#register()} 之后调用。 */
    public static void register() {
        CCHESS = register("cchess", new BlockItem(ModBlocks.CCHESS, new Item.Properties()));
        GOMOKU = register("gomoku", new BlockItem(ModBlocks.GOMOKU, new Item.Properties()));
        GO9 = register("go9", new BlockItem(ModBlocks.GO9, new Item.Properties()));
        GO19 = register("go19", new BlockItem(ModBlocks.GO19, new Item.Properties()));
    }

    private static <T extends Item> T register(String id, T item) {
        return Registry.register(BuiltInRegistries.ITEM,
                new ResourceLocation(QishengChess.MOD_ID, id), item);
    }
}
