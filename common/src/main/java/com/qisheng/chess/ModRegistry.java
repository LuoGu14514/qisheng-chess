package com.qisheng.chess;

import com.qisheng.chess.block.ModBlocks;
import com.qisheng.chess.item.ModCreativeTabs;
import com.qisheng.chess.item.ModItems;
import com.qisheng.chess.tileentity.ModBlockEntities;

/**
 * Mod 总注册中心
 *
 * 在 common 初始化时(fabric + neoforge 都调)调用 {@link #init()}
 *
 * 注册顺序(必须,存在依赖链):
 *  1. ModBlocks      — 方块本体(1.20.1 原生 Registry)
 *  2. ModItems       — BlockItem,依赖 ModBlocks
 *  3. ModBlockEntities — 共享 BlockEntityType,依赖 ModBlocks
 *  4. ModCreativeTabs  — 创造栏,依赖 ModItems
 *  5. ModNetwork — 注册拆到 fabric / fabric.client entrypoint 调用 registerServer/registerClient
 *  (走 Fabric API,与任何跨平台注册库类路径无关)
 *
 * <p>v0.4.22 起全部改走 vanilla {@code Registry.register},彻底移除
 * Architectury 运行时依赖:纯净 1.20.1 Fabric 服务端只需 Fabric API 即可加载。
 */
public final class ModRegistry {
    private ModRegistry() {}

    public static void init() {
        ModBlocks.register();
        ModItems.register();
        ModBlockEntities.register();
        ModCreativeTabs.register();
    }
}