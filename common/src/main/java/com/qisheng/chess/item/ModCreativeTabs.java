package com.qisheng.chess.item;

import com.qisheng.chess.QishengChess;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;

/**
 * 创造栏标签注册（1.20.1 原生 {@link Registry}）。
 *
 * <p>单一标签 {@code qisheng_chess},图标与内容均为四种棋盘方块物品。
 * 1.20.1 的 {@link CreativeModeTab} 不再需要 {@code ResourceKey},
 * 用 vanilla {@link CreativeModeTab#builder(CreativeModeTab.Row, int)} 即可,
 * 与 Fabric API 的 {@code FabricItemGroup.builder()} 等价。
 *
 * <p><b>v0.4.22 起不再依赖 Architectury</b>:直接用 vanilla
 * {@link Registry#register} 注册。
 */
public final class ModCreativeTabs {
    private ModCreativeTabs() {}

    public static CreativeModeTab CCHESS_TAB;

    /** 必须在 {@link ModItems#register()} 之后调用。 */
    public static void register() {
        CCHESS_TAB = Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB,
                new ResourceLocation(QishengChess.MOD_ID, QishengChess.MOD_ID),
                CreativeModeTab.builder(CreativeModeTab.Row.TOP, 0)
                        .title(Component.translatable("itemGroup." + QishengChess.MOD_ID))
                        .icon(() -> new ItemStack(ModItems.CCHESS))
                        .displayItems((params, output) -> {
                            output.accept(ModItems.CCHESS);
                            output.accept(ModItems.GOMOKU);
                            output.accept(ModItems.GO9);
                            output.accept(ModItems.GO19);
                        })
                        .build());
    }
}
