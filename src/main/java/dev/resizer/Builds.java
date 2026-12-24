package dev.resizer;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** What each player has selected, copied and done. */
public final class Builds {
    private static final int MAX_VOLUME = 1_000_000;
    private static final int MAX_BLOCKS = 20_000;
    private static final int GHOST_LIMIT = 300;
    private static final double MIN = 1.0 / 64, MAX = 64;

    record Piece(BlockPos rel, BlockState state, boolean shown) {}

    private static final class Session {
        BlockPos first, second;
        List<Piece> clipboard;
        int sx, sy, sz;
        double scale = 1, stretchX = 1, stretchY = 1, stretchZ = 1;
        final Deque<Runnable> undo = new ArrayDeque<>();
        final List<String> ghosts = new ArrayList<>();
        ServerLevel ghostLevel;
        String ghostKey = "";
        int version;

        double kx() { return scale * stretchX; }
        double ky() { return scale * stretchY; }
        double kz() { return scale * stretchZ; }
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static int ticks;

    private static Session session(ServerPlayer p) {
        return SESSIONS.computeIfAbsent(p.getUUID(), k -> new Session());
    }

    static void say(ServerPlayer p, String text) {
        p.sendOverlayMessage(Component.literal(text));
    }

    private static boolean ready(ServerPlayer p) {
        if (p.hasInfiniteMaterials() && session(p).clipboard != null) return true;
        say(p, "Copy a build or load a blueprint first (Creative mode).");
        return false;
    }

    static boolean hasClipboard(ServerPlayer p) {
        return session(p).clipboard != null;
    }

    static void setFirst(ServerPlayer p, BlockPos pos) {
        Session s = session(p);
        if (s.clipboard != null || pos.equals(s.first)) return;
        s.first = pos.immutable();
        say(p, "Corner 1: " + pos.toShortString());
    }

    static void setSecond(ServerPlayer p, BlockPos pos) {
        session(p).second = pos.immutable();
        say(p, "Corner 2: " + pos.toShortString() + ". Sneak + right click to copy.");
    }

    static void toggleMode(ServerPlayer p) {
        Session s = session(p);
        if (s.clipboard == null) {
            copy(p, s);
            return;
        }
        clearGhosts(s);
        s.clipboard = null;
        s.first = s.second = null;
        say(p, "Cleared. Select a new area.");
    }

    private static void copy(ServerPlayer p, Session s) {
        if (s.first == null || s.second == null) {
            say(p, "Set both corners first (left click, then right click).");
            return;
        }
        ServerLevel level = (ServerLevel) p.level();
        BlockPos a = BlockPos.min(s.first, s.second), b = BlockPos.max(s.first, s.second);
        int sx = b.getX() - a.getX() + 1, sy = b.getY() - a.getY() + 1, sz = b.getZ() - a.getZ() + 1;
        if ((long) sx * sy * sz > MAX_VOLUME) {
            say(p, "Selection too big.");
            return;
        }
        List<Piece> pieces = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(a, b)) {
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || state.is(Resizer.SCALED_BLOCK)) continue;
            boolean hidden = true;
            for (Direction d : Direction.values()) {
                BlockPos n = pos.relative(d);
                boolean inside = n.getX() >= a.getX() && n.getX() <= b.getX() && n.getY() >= a.getY()
                        && n.getY() <= b.getY() && n.getZ() >= a.getZ() && n.getZ() <= b.getZ();
                if (!inside || !level.getBlockState(n).isSolidRender()) {
                    hidden = false;
                    break;
                }
            }
            pieces.add(new Piece(pos.subtract(a), state, !hidden));
        }
        if (pieces.isEmpty() || pieces.size() > MAX_BLOCKS) {
            say(p, pieces.isEmpty() ? "Nothing to copy." : "Too many blocks (max " + MAX_BLOCKS + ").");
            return;
        }
        load(s, pieces, sx, sy, sz);
        say(p, "Copied " + pieces.size() + " blocks. Press M for the menu.");
    }

    private static void load(Session s, List<Piece> pieces, int sx, int sy, int sz) {
        s.clipboard = pieces;
        s.sx = sx;
        s.sy = sy;
        s.sz = sz;
        s.scale = s.stretchX = s.stretchY = s.stretchZ = 1;
        s.version++;
    }

    static void step(ServerPlayer p, int direction) {
        double now = session(p).scale;
        setScale(p, direction > 0 ? (now < 2 ? now + Math.min(now, 0.25) : now + 1)
                : (now > 2 ? now - 1 : now > 0.25 ? now - 0.25 : now / 2));
    }

    static void setScale(ServerPlayer p, double scale) {
        if (!ready(p)) return;
        Session s = session(p);
        s.scale = Math.max(MIN, Math.min(MAX, scale));
        s.version++;
        size(p, s);
    }

    static void stretch(ServerPlayer p, double x, double y, double z) {
        if (!ready(p)) return;
        Session s = session(p);
        s.stretchX = x;
        s.stretchY = y;
        s.stretchZ = z;
        s.version++;
        size(p, s);
    }

    private static void size(ServerPlayer p, Session s) {
        say(p, String.format(Locale.ROOT, "Scale x%s  (%.2f x %.2f x %.2f)",
                s.scale, s.sx * s.kx(), s.sy * s.ky(), s.sz * s.kz()));
    }

    static void rotate(ServerPlayer p) {
        if (!ready(p)) return;
        Session s = session(p);
        s.clipboard = s.clipboard.stream().map(c -> new Piece(
                new BlockPos(s.sz - 1 - c.rel().getZ(), c.rel().getY(), c.rel().getX()),
                c.state().rotate(Rotation.CLOCKWISE_90), c.shown())).toList();
        int x = s.sx;
        s.sx = s.sz;
        s.sz = x;
        double k = s.stretchX;
        s.stretchX = s.stretchZ;
        s.stretchZ = k;
        s.version++;
        say(p, "Rotated.");
    }

    static void mirror(ServerPlayer p) {
        if (!ready(p)) return;
        Session s = session(p);
        s.clipboard = s.clipboard.stream().map(c -> new Piece(
                new BlockPos(s.sx - 1 - c.rel().getX(), c.rel().getY(), c.rel().getZ()),
                c.state().mirror(Mirror.FRONT_BACK), c.shown())).toList();
        s.version++;
        say(p, "Mirrored.");
    }

    private static BlockPos origin(Session s, BlockPos clicked, Direction face) {
        int w = (int) Math.ceil(s.sx * s.kx() - 1e-6);
        int h = (int) Math.ceil(s.sy * s.ky() - 1e-6);
        int d = (int) Math.ceil(s.sz * s.kz() - 1e-6);
        int x = face == Direction.EAST ? 0 : face == Direction.WEST ? -(w - 1) : -((w - 1) / 2);
        int y = face == Direction.DOWN ? -(h - 1) : 0;
        int z = face == Direction.SOUTH ? 0 : face == Direction.NORTH ? -(d - 1) : -((d - 1) / 2);
        return clicked.relative(face).offset(x, y, z);
    }

    private static List<Part> parts(Session s, BlockPos o) {
        return s.clipboard.stream().map(c -> new Part(c.state(),
                o.getX() + c.rel().getX() * s.kx(), o.getY() + c.rel().getY() * s.ky(), o.getZ() + c.rel().getZ() * s.kz(),
                s.kx(), s.ky(), s.kz(), c.shown() ? "?" : "")).toList();
    }

    static void place(ServerPlayer p, BlockPos clicked, Direction face) {
        Session s = session(p);
        ServerLevel level = (ServerLevel) p.level();
        BlockPos o = origin(s, clicked, face);
        clearGhosts(s);
        if (p.getMainHandItem().is(Resizer.LIVE_WAND)) {
            say(p, Live.place(p, s.clipboard, s.sx, s.sy, s.sz, o, s.kx(), s.ky(), s.kz())
                    ? "Placed live build." : "No room, or selection too big for a live build.");
            return;
        }
        if (s.kx() == 1 && s.ky() == 1 && s.kz() == 1) {
            placeReal(p, s, level, o);
            return;
        }
        if (Math.ceil(s.sx * s.kx()) * Math.ceil(s.sy * s.ky()) * Math.ceil(s.sz * s.kz()) > 200_000) {
            say(p, "Result too big. Lower the scale.");
            return;
        }
        String id = UUID.randomUUID().toString();
        if (!World.place(level, id, parts(s, o), true)) {
            say(p, "Not enough room, or too much detail at this scale.");
            return;
        }
        Part sample = parts(s, o).get(0);
        BlockPos anchor = World.cells(sample).get(0);
        s.undo.push(() -> {
            if (level.getBlockEntity(anchor) instanceof ScaledBlockEntity be && be.buildId().equals(id)) {
                World.remove(level, be);
            }
        });
        say(p, "Placed.");
    }

    /** At 1x, place ordinary blocks so that everything works. */
    private static void placeReal(ServerPlayer p, Session s, ServerLevel level, BlockPos o) {
        for (Piece c : s.clipboard) {
            if (!level.getBlockState(o.offset(c.rel())).canBeReplaced()) {
                say(p, "Not enough room.");
                return;
            }
        }
        Map<BlockPos, BlockState> before = new LinkedHashMap<>();
        for (Piece c : s.clipboard) {
            BlockPos pos = o.offset(c.rel());
            before.put(pos, level.getBlockState(pos));
            level.setBlock(pos, c.state(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        s.undo.push(() -> before.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_CLIENTS)));
        say(p, "Placed real blocks.");
    }

    static void remove(ServerPlayer p, BlockPos clicked) {
        ServerLevel level = (ServerLevel) p.level();
        if (!(level.getBlockEntity(clicked) instanceof ScaledBlockEntity hit)) return;
        World.Build gone = World.remove(level, hit);
        session(p).undo.push(() -> World.place(level, gone.id(), gone.parts(), false));
        say(p, "Removed build. Z to undo.");
    }

    static void addUndo(ServerPlayer p, Runnable action) {
        session(p).undo.push(action);
    }

    static void undo(ServerPlayer p) {
        Runnable action = session(p).undo.poll();
        if (action == null || !p.hasInfiniteMaterials()) {
            say(p, "Nothing to undo.");
            return;
        }
        action.run();
        say(p, "Undone.");
    }

    private static Path blueprint(String name) {
        return FabricLoader.getInstance().getConfigDir().resolve("resizer").resolve(name + ".json");
    }

    static void save(ServerPlayer p, String name) {
        if (!ready(p) || !name.matches("[A-Za-z0-9_-]{1,32}")) return;
        Session s = session(p);
        JsonObject root = new JsonObject();
        root.addProperty("x", s.sx);
        root.addProperty("y", s.sy);
        root.addProperty("z", s.sz);
        JsonArray blocks = new JsonArray();
        for (Piece c : s.clipboard) {
            JsonObject o = new JsonObject();
            o.addProperty("pos", c.rel().asLong());
            o.addProperty("shown", c.shown());
            o.add("state", BlockState.CODEC.encodeStart(JsonOps.INSTANCE, c.state()).getOrThrow());
            blocks.add(o);
        }
        root.add("blocks", blocks);
        try {
            Files.createDirectories(blueprint(name).getParent());
            Files.writeString(blueprint(name), root.toString());
            say(p, "Saved " + name);
        } catch (Exception e) {
            say(p, "Could not save: " + e.getMessage());
        }
    }

    static void open(ServerPlayer p, String name) {
        if (!p.hasInfiniteMaterials() || !name.matches("[A-Za-z0-9_-]{1,32}")) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(blueprint(name))).getAsJsonObject();
            List<Piece> pieces = new ArrayList<>();
            for (var element : root.getAsJsonArray("blocks")) {
                JsonObject o = element.getAsJsonObject();
                pieces.add(new Piece(BlockPos.of(o.get("pos").getAsLong()),
                        BlockState.CODEC.parse(JsonOps.INSTANCE, o.get("state")).getOrThrow(),
                        o.get("shown").getAsBoolean()));
            }
            load(session(p), pieces, root.get("x").getAsInt(), root.get("y").getAsInt(), root.get("z").getAsInt());
            say(p, "Loaded " + name);
        } catch (Exception e) {
            say(p, "Could not load " + name);
        }
    }

    static void shrinkPlayer(ServerPlayer p, double scale) {
        if (!p.hasInfiniteMaterials()) return;
        Displays.run((ServerLevel) p.level(), "attribute " + p.getStringUUID()
                + " minecraft:scale base set " + scale);
        say(p, "Your size: x" + scale);
    }

    static void menu(ServerPlayer p) {
        p.sendSystemMessage(row("Size ", "[Smaller]", "shrink", "[Bigger]", "grow", "[x0.25]", "scale 0.25",
                "[x1]", "scale 1", "[x4]", "scale 4"));
        p.sendSystemMessage(row("Shape ", "[Rotate]", "rotate", "[Mirror]", "mirror", "[Taller]", "stretch 1 2 1",
                "[Wider]", "stretch 2 1 2", "[Normal]", "stretch 1 1 1"));
        p.sendSystemMessage(row("You ", "[Tiny]", "me 0.25", "[Small]", "me 0.5", "[Normal]", "me 1", "[Big]", "me 2"));
        p.sendSystemMessage(row("", "[Undo]", "undo"));
    }

    private static MutableComponent row(String title, String... buttons) {
        MutableComponent line = Component.literal(title);
        for (int i = 0; i < buttons.length; i += 2) {
            ClickEvent click = new ClickEvent.RunCommand("/resizer " + buttons[i + 1]);
            line.append(Component.literal(buttons[i] + " ").withStyle(style -> style.withClickEvent(click)));
        }
        return line;
    }

    static void clearGhosts(Session s) {
        for (String id : s.ghosts) Displays.discard(s.ghostLevel, id);
        s.ghosts.clear();
        s.ghostKey = "";
    }

    static void forget(ServerPlayer p) {
        Session s = SESSIONS.remove(p.getUUID());
        if (s != null) clearGhosts(s);
    }

    static void forgetAll() {
        SESSIONS.values().forEach(Builds::clearGhosts);
        SESSIONS.clear();
    }

    static void tick(MinecraftServer server) {
        Displays.tick();
        if (++ticks % 5 != 0) return;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            Session s = SESSIONS.get(p.getUUID());
            if (s == null) continue;
            ServerLevel level = (ServerLevel) p.level();
            if (!Resizer.isWand(p.getMainHandItem())) {
                clearGhosts(s);
                continue;
            }
            if (s.clipboard != null) {
                HitResult hit = p.pick(20, 1.0F, false);
                if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) continue;
                BlockPos o = origin(s, block.getBlockPos(), block.getDirection());
                Vec3 a = Vec3.atLowerCornerOf(o);
                outline(level, a, a.add(s.sx * s.kx(), s.sy * s.ky(), s.sz * s.kz()));
                String key = o.asLong() + ":" + s.version;
                if (key.equals(s.ghostKey)) continue;
                clearGhosts(s);
                s.ghostKey = key;
                s.ghostLevel = level;
                List<Part> preview = parts(s, o).stream().filter(x -> !x.entity().isEmpty()).toList();
                if (preview.size() <= GHOST_LIMIT) {
                    for (Part part : preview) s.ghosts.add(Displays.summon(level, part, false, true));
                }
            } else if (s.first != null && s.second != null) {
                outline(level, Vec3.atLowerCornerOf(BlockPos.min(s.first, s.second)),
                        Vec3.atLowerCornerOf(BlockPos.max(s.first, s.second).offset(1, 1, 1)));
            }
        }
    }

    private static void outline(ServerLevel level, Vec3 a, Vec3 b) {
        for (double y : new double[] {a.y, b.y}) {
            for (double z : new double[] {a.z, b.z}) line(level, new Vec3(a.x, y, z), new Vec3(b.x, y, z));
            for (double x : new double[] {a.x, b.x}) line(level, new Vec3(x, y, a.z), new Vec3(x, y, b.z));
        }
        for (double x : new double[] {a.x, b.x}) {
            for (double z : new double[] {a.z, b.z}) line(level, new Vec3(x, a.y, z), new Vec3(x, b.y, z));
        }
    }

    private static void line(ServerLevel level, Vec3 a, Vec3 b) {
        int n = Math.min(64, Math.max(1, (int) (a.distanceTo(b) * 2)));
        for (int i = 0; i <= n; i++) {
            Vec3 v = a.lerp(b, (double) i / n);
            level.sendParticles(ParticleTypes.END_ROD, v.x, v.y, v.z, 1, 0, 0, 0, 0);
        }
    }
}
