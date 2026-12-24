package dev.resizer;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.fabricmc.api.ModInitializer;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;

public class Resizer implements ModInitializer {
    public static final String ID = "resizer";
    public static Block SCALED_BLOCK;
    public static BlockEntityType<ScaledBlockEntity> SCALED_ENTITY;
    public static Item WAND;
    public static Item LIVE_WAND;
    public static Block RAY_BLOCK;
    public static BlockEntityType<RayEntity> RAY_ENTITY;
    public static Item RAY_ITEM;
    public static Item RAY_GUN;

    static boolean isWand(ItemStack stack) {
        return stack.is(WAND) || stack.is(LIVE_WAND);
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(ID, path);
    }

    @Override
    public void onInitialize() {
        ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, id("scaled"));
        SCALED_BLOCK = Registry.register(BuiltInRegistries.BLOCK, blockKey, new ScaledBlock(
                BlockBehaviour.Properties.of()
                        .setId(blockKey)
                        .strength(-1.0F, 3600000.0F)
                        .noLootTable()
                        .noOcclusion()
                        .lightLevel(state -> state.getValue(ScaledBlock.LIGHT))
                        .dynamicShape()));

        SCALED_ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, id("scaled"),
                FabricBlockEntityTypeBuilder.create(ScaledBlockEntity::new, SCALED_BLOCK).build());

        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, id("wand"));
        WAND = Registry.register(BuiltInRegistries.ITEM, itemKey,
                new WandItem(new Item.Properties().setId(itemKey).stacksTo(1)));

        ResourceKey<Item> liveKey = ResourceKey.create(Registries.ITEM, id("live_wand"));
        LIVE_WAND = Registry.register(BuiltInRegistries.ITEM, liveKey,
                new WandItem(new Item.Properties().setId(liveKey).stacksTo(1)));

        ResourceKey<Block> rayKey = ResourceKey.create(Registries.BLOCK, id("shrink_ray"));
        RAY_BLOCK = Registry.register(BuiltInRegistries.BLOCK, rayKey,
                new RayBlock(BlockBehaviour.Properties.of().setId(rayKey).strength(1.5F)));
        RAY_ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, id("shrink_ray"),
                FabricBlockEntityTypeBuilder.create(RayEntity::new, RAY_BLOCK).build());

        ResourceKey<Item> rayItemKey = ResourceKey.create(Registries.ITEM, id("shrink_ray"));
        RAY_ITEM = Registry.register(BuiltInRegistries.ITEM, rayItemKey,
                new BlockItem(RAY_BLOCK, new Item.Properties().setId(rayItemKey).useBlockDescriptionPrefix()));
        ResourceKey<Item> gunKey = ResourceKey.create(Registries.ITEM, id("ray_gun"));
        RAY_GUN = Registry.register(BuiltInRegistries.ITEM, gunKey,
                new RayGun(new Item.Properties().setId(gunKey).stacksTo(1)));

        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(out -> {
                    out.accept(WAND);
                    out.accept(LIVE_WAND);
                    out.accept(RAY_ITEM);
                    out.accept(RAY_GUN);
                });

        // Left click with the wand: set corner 1, or (sneaking) delete a placed build.
        AttackBlockCallback.EVENT.register((player, level, hand, pos, side) -> {
            if (!isWand(player.getItemInHand(hand))) return InteractionResult.PASS;
            if (player instanceof ServerPlayer sp && sp.hasInfiniteMaterials()) {
                if (sp.isShiftKeyDown()) Builds.remove(sp, pos);
                else Builds.setFirst(sp, pos);
            }
            return InteractionResult.SUCCESS; // never break blocks with the wand
        });

        // Creative players break, use and build mini blocks one at a time.
        AttackBlockCallback.EVENT.register((player, level, hand, pos, side) -> {
            if (isWand(player.getItemInHand(hand)) || !level.getBlockState(pos).is(SCALED_BLOCK)) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer sp && sp.hasInfiniteMaterials()
                    && level.getBlockEntity(pos) instanceof ScaledBlockEntity be) {
                ServerLevel world = (ServerLevel) sp.level();
                Part part = World.partAt(be, sp.pick(8, 1.0F, false).getLocation());
                if (part != null && !Live.breakBlock(world, be.buildId(), part)) {
                    World.reveal(world, be, part);
                    Displays.discard(world, part.entity());
                    World.edit(world, be, part, null);
                    Builds.addUndo(sp, () -> World.edit(world, be, null,
                            part.with(part.state(), Displays.summon(world, part, false, false))));
                }
            }
            return InteractionResult.SUCCESS;
        });

        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            BlockPos pos = hit.getBlockPos();
            if (isWand(player.getItemInHand(hand)) || !level.getBlockState(pos).is(SCALED_BLOCK)
                    || !player.hasInfiniteMaterials()) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer sp && hand == InteractionHand.MAIN_HAND
                    && level.getBlockEntity(pos) instanceof ScaledBlockEntity be) {
                ServerLevel world = (ServerLevel) sp.level();
                Part part = World.partAt(be, hit.getLocation());
                if (part == null) return InteractionResult.SUCCESS;
                Block holding = player.getItemInHand(hand).getItem() instanceof BlockItem held ? held.getBlock() : null;
                if (Live.interact(sp, be.buildId(), part, hit.getDirection(), holding)) return InteractionResult.SUCCESS;
                if (player.getItemInHand(hand).getItem() instanceof BlockItem item) {
                    Direction face = hit.getDirection();
                    BlockState state = item.getBlock().defaultBlockState();
                    if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
                        state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, sp.getDirection().getOpposite());
                    }
                    Part spot = new Part(state, part.x() + face.getStepX() * part.sx(),
                            part.y() + face.getStepY() * part.sy(), part.z() + face.getStepZ() * part.sz(),
                            part.sx(), part.sy(), part.sz(), "");
                    Part added = spot.with(state, Displays.summon(world, spot, true, false));
                    if (World.edit(world, be, null, added)) {
                        Builds.addUndo(sp, () -> {
                            Displays.discard(world, added.entity());
                            World.edit(world, be, added, null);
                        });
                    } else {
                        Displays.discard(world, added.entity());
                    }
                } else {
                    World.toggle(world, be, part);
                }
            }
            return InteractionResult.SUCCESS;
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(Commands.literal(ID)
                        .then(simple("grow", p -> Builds.step(p, 1)))
                        .then(simple("shrink", p -> Builds.step(p, -1)))
                        .then(simple("rotate", Builds::rotate))
                        .then(simple("mirror", Builds::mirror))
                        .then(simple("undo", Builds::undo))
                        .then(simple("menu", Builds::menu))
                        .then(Commands.literal("scale").then(number("factor", 0.015625, 64).executes(c -> {
                            Builds.setScale(c.getSource().getPlayerOrException(), DoubleArgumentType.getDouble(c, "factor"));
                            return 1;
                        })))
                        .then(Commands.literal("me").then(number("size", 0.0625, 16).executes(c -> {
                            Builds.shrinkPlayer(c.getSource().getPlayerOrException(), DoubleArgumentType.getDouble(c, "size"));
                            return 1;
                        })))
                        .then(Commands.literal("stretch").then(number("x", 0.1, 10).then(number("y", 0.1, 10)
                                .then(number("z", 0.1, 10).executes(c -> {
                                    Builds.stretch(c.getSource().getPlayerOrException(),
                                            DoubleArgumentType.getDouble(c, "x"),
                                            DoubleArgumentType.getDouble(c, "y"),
                                            DoubleArgumentType.getDouble(c, "z"));
                                    return 1;
                                })))))
                        .then(Commands.literal("save").then(Commands.argument("name", StringArgumentType.word()).executes(c -> {
                            Builds.save(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"));
                            return 1;
                        })))
                        .then(Commands.literal("load").then(Commands.argument("name", StringArgumentType.word()).executes(c -> {
                            Builds.open(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"));
                            return 1;
                        })))));

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Builds.tick(server);
            Live.tick(server);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(Live::load);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> Builds.forget(handler.player));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> Builds.forgetAll());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> simple(String name, Consumer<ServerPlayer> action) {
        return Commands.literal(name).executes(c -> {
            action.accept(c.getSource().getPlayerOrException());
            return 1;
        });
    }

    private static RequiredArgumentBuilder<CommandSourceStack, Double> number(String name, double min, double max) {
        return Commands.argument(name, DoubleArgumentType.doubleArg(min, max));
    }
}
