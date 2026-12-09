package dev.axiomwegui.selection;

import com.moulberry.axiom.collections.PositionSet;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.AbstractRegion;
import com.sk89q.worldedit.regions.RegionOperationException;
import com.sk89q.worldedit.world.World;
import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.Tr;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.lang.reflect.Method;
import java.util.Iterator;
import java.util.NoSuchElementException;
import net.minecraft.core.BlockPos;

/**
 * A WorldEdit region with the exact shape of an Axiom selection (magic, lasso, freehand...).
 * The position set is a private copy made on the client thread and is never changed; moving the region
 * ({@code //move -s}, {@code //stack -s}) only changes an offset. Expanding or contracting is not supported.
 */
public final class AxiomShapeRegion extends AbstractRegion {
    private final PositionSet positions;
    private final BlockVector3 baseMin;
    private final BlockVector3 baseMax;
    private final long count;
    private BlockVector3 offset = BlockVector3.ZERO;

    public AxiomShapeRegion(World world, PositionSet positions, BlockPos min, BlockPos max) {
        this(world, positions, BlockVector3.at(min.getX(), min.getY(), min.getZ()),
            BlockVector3.at(max.getX(), max.getY(), max.getZ()), countOf(positions), BlockVector3.ZERO);
    }

    /**
     * {@code PositionSet.count()} was {@code int} in Axiom 6.1.5 and {@code long} in 6.2.0, so a direct
     * call would be binary-incompatible with one of them. Resolved by name once (like
     * {@link SelectionSync#sizeOf}); the maintained counter makes this O(1) instead of a full
     * {@code forEach} pass over the selection. Falls back to counting through {@code forEach}
     * (unchanged on both versions) if the method cannot be resolved.
     */
    private static final Method COUNT_METHOD = findCountMethod();

    private static Method findCountMethod() {
        try {
            return PositionSet.class.getMethod("count");
        } catch (ReflectiveOperationException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not find PositionSet.count(); counting AxiomShapeRegion positions by iteration", e);
            return null;
        }
    }

    private static long countOf(PositionSet positions) {
        if (COUNT_METHOD != null) {
            try {
                return ((Number) COUNT_METHOD.invoke(positions)).longValue();
            } catch (ReflectiveOperationException e) {
                AxiomWorldEditGui.LOGGER.warn("Could not read the Axiom selection size; counting positions by iteration", e);
            }
        }
        long[] count = {0};
        positions.forEach((x, y, z) -> count[0]++);
        return count[0];
    }

    private AxiomShapeRegion(World world, PositionSet positions, BlockVector3 baseMin, BlockVector3 baseMax, long count,
                             BlockVector3 offset) {
        super(world);
        this.positions = positions;
        this.baseMin = baseMin;
        this.baseMax = baseMax;
        this.count = count;
        this.offset = offset;
    }

    /** Calls the consumer for every block of the region, offset included. */
    public void forEachPosition(PositionVisitor visitor) {
        int dx = offset.getX();
        int dy = offset.getY();
        int dz = offset.getZ();
        positions.forEach((x, y, z) -> visitor.accept(x + dx, y + dy, z + dz));
    }

    @FunctionalInterface
    public interface PositionVisitor {
        void accept(int x, int y, int z);
    }

    public boolean isUnmoved() {
        return offset.equals(BlockVector3.ZERO);
    }

    @Override
    public BlockVector3 getMinimumPoint() {
        return baseMin.add(offset);
    }

    @Override
    public BlockVector3 getMaximumPoint() {
        return baseMax.add(offset);
    }

    @Override
    public long getVolume() {
        return count;
    }

    @Override
    public boolean contains(BlockVector3 position) {
        return positions.contains(position.getX() - offset.getX(), position.getY() - offset.getY(),
            position.getZ() - offset.getZ());
    }

    @Override
    public Iterator<BlockVector3> iterator() {
        LongArrayList packed = new LongArrayList((int) Math.min(count, Integer.MAX_VALUE));
        positions.forEach((x, y, z) -> packed.add(BlockPos.asLong(x, y, z)));
        int dx = offset.getX();
        int dy = offset.getY();
        int dz = offset.getZ();
        return new Iterator<>() {
            private int index = 0;

            @Override
            public boolean hasNext() {
                return index < packed.size();
            }

            @Override
            public BlockVector3 next() {
                if (index >= packed.size()) {
                    throw new NoSuchElementException();
                }
                long p = packed.getLong(index++);
                return BlockVector3.at(BlockPos.getX(p) + dx, BlockPos.getY(p) + dy, BlockPos.getZ(p) + dz);
            }
        };
    }

    @Override
    public void expand(BlockVector3... changes) throws RegionOperationException {
        throw new RegionOperationException(Tr.t("selection.shape_fixed"));
    }

    @Override
    public void contract(BlockVector3... changes) throws RegionOperationException {
        throw new RegionOperationException(Tr.t("selection.shape_fixed"));
    }

    @Override
    public void shift(BlockVector3 change) {
        offset = offset.add(change);
    }

    @Override
    public AxiomShapeRegion clone() {
        return new AxiomShapeRegion(getWorld(), positions, baseMin, baseMax, count, offset);
    }
}
