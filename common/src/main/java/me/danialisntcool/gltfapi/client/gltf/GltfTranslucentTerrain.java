package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.SectionPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

// Water and stained glass write depth, so a blended model behind them has to be drawn first and one in front of them last.
final class GltfTranslucentTerrain {
    interface Blocks {
        boolean empty(int sectionX, int sectionY, int sectionZ);

        int kind(int x, int y, int z);
    }

    private static final int MAX_STEPS = 1024;
    private static final float SHRINK = 0.96F;

    private static final class World implements Blocks {
        private final Long2BooleanOpenHashMap sections = new Long2BooleanOpenHashMap();
        private final Reference2IntOpenHashMap<BlockState> kinds = new Reference2IntOpenHashMap<>();
        private final RandomSource random = RandomSource.create(0);
        private ClientLevel level;
        private long frame = -1;
        private long lastKey;
        private LevelChunkSection lastSection;
        private boolean lastEmpty;
        private boolean known;

        World() {
            kinds.defaultReturnValue(-1);
        }

        void open() {
            if (frame != GltfFrame.index()) sections.clear();
            frame = GltfFrame.index();
            level = Minecraft.getInstance().level;
        }

        void close() {
            level = null;
            lastSection = null;
            known = false;
        }

        private LevelChunkSection section(int x, int y, int z) {
            var chunk = level.getChunkSource().getChunkNow(x, z);
            if (chunk == null) return null;
            int index = chunk.getSectionIndexFromSectionY(y);
            return index < 0 || index >= chunk.getSectionsCount() ? null : chunk.getSection(index);
        }

        @Override
        public boolean empty(int x, int y, int z) {
            long key = SectionPos.asLong(x, y, z);
            if (known && key == lastKey) return lastEmpty;
            lastSection = section(x, y, z);
            if (sections.containsKey(key)) {
                lastEmpty = sections.get(key);
            } else {
                lastEmpty = lastSection == null || lastSection.hasOnlyAir() || !lastSection.maybeHas(state -> kind(state) != 0);
                sections.put(key, lastEmpty);
            }
            lastKey = key;
            known = true;
            return lastEmpty;
        }

        @Override
        public int kind(int x, int y, int z) {
            LevelChunkSection section = known && lastKey == SectionPos.asLong(x >> 4, y >> 4, z >> 4) ? lastSection : section(x >> 4, y >> 4, z >> 4);
            return section == null ? 0 : kind(section.getBlockState(x & 15, y & 15, z & 15));
        }

        private int kind(BlockState state) {
            int known = kinds.getInt(state);
            if (known >= 0) return known;
            Object owner = null;
            var fluid = state.getFluidState();
            if (!fluid.isEmpty() && ItemBlockRenderTypes.getRenderLayer(fluid) == RenderType.translucent()) owner = fluid.getFluidType();
            var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
            if (!state.isAir() && Platform.isTranslucent(state, model, random)) owner = state.getBlock();
            int kind = owner == null ? 0 : System.identityHashCode(owner) & 0x7ffffffe | 1;
            kinds.put(state, kind);
            return kind;
        }
    }

    private static final World WORLD = new World();
    private static final Matrix4f LAST_VIEW = new Matrix4f();
    private static final Vector3f POINT = new Vector3f();
    private static GltfRenderState lastState;
    private static long lastFrame;
    private static boolean lastResult;

    private GltfTranslucentTerrain() {
    }

    static boolean hides(GltfModel model, GltfRenderState state, Matrix4f view, Vec3 camera) {
        if (camera == null || Minecraft.getInstance().level == null) return false;
        if (state == lastState && lastFrame == GltfFrame.index() && LAST_VIEW.equals(view)) return lastResult;
        WORLD.open();
        lastState = state;
        lastFrame = GltfFrame.index();
        LAST_VIEW.set(view);
        try {
            return lastResult = hides(WORLD, state.box(model), view, camera);
        } finally {
            WORLD.close();
        }
    }

    static boolean hides(Blocks blocks, float[] box, Matrix4f view, Vec3 camera) {
        float x = (box[0] + box[3]) * 0.5F, y = (box[1] + box[4]) * 0.5F, z = (box[2] + box[5]) * 0.5F;
        float dx = (box[3] - box[0]) * 0.5F * SHRINK, dy = (box[4] - box[1]) * 0.5F * SHRINK, dz = (box[5] - box[2]) * 0.5F * SHRINK;
        var inverse = Platform.inverseView();
        for (int corner = -1; corner < 8; corner++) {
            if (corner < 0) POINT.set(x, y, z);
            else POINT.set((corner & 1) == 0 ? x - dx : x + dx, (corner & 2) == 0 ? y - dy : y + dy, (corner & 4) == 0 ? z - dz : z + dz);
            view.transformPosition(POINT);
            if (POINT.z >= 0) continue;
            inverse.transform(POINT);
            if (crosses(blocks, camera.x, camera.y, camera.z, POINT.x, POINT.y, POINT.z)) return true;
        }
        return false;
    }

    static boolean crosses(Blocks blocks, double x, double y, double z, double dx, double dy, double dz) {
        int bx = floor(x), by = floor(y), bz = floor(z);
        int previous = -1;
        for (int step = 0; step < MAX_STEPS; step++) {
            boolean empty = blocks.empty(bx >> 4, by >> 4, bz >> 4);
            int kind = empty ? 0 : blocks.kind(bx, by, bz);
            if (previous >= 0 && kind != previous) return true;
            previous = kind;
            int shift = empty ? 4 : 0, size = 1 << shift;
            int lowX = bx >> shift << shift, lowY = by >> shift << shift, lowZ = bz >> shift << shift;
            double tx = exit(x, dx, lowX, size), ty = exit(y, dy, lowY, size), tz = exit(z, dz, lowZ, size);
            double t = Math.min(tx, Math.min(ty, tz));
            if (t >= 1) return false;
            bx = tx == t ? dx > 0 ? lowX + size : lowX - 1 : clamp(floor(x + dx * t), lowX, size);
            by = ty == t ? dy > 0 ? lowY + size : lowY - 1 : clamp(floor(y + dy * t), lowY, size);
            bz = tz == t ? dz > 0 ? lowZ + size : lowZ - 1 : clamp(floor(z + dz * t), lowZ, size);
        }
        return true;
    }

    private static double exit(double start, double delta, int low, int size) {
        return delta > 0 ? (low + size - start) / delta : delta < 0 ? (low - start) / delta : Double.POSITIVE_INFINITY;
    }

    private static int clamp(int value, int low, int size) {
        return Math.max(low, Math.min(low + size - 1, value));
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    static void clear() {
        WORLD.sections.clear();
        WORLD.kinds.clear();
        WORLD.close();
        lastState = null;
    }
}
