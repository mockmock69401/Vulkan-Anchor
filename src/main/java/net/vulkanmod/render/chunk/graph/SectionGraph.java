package net.vulkanmod.render.chunk.graph;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.vulkanmod.Initializer;
import net.vulkanmod.interfaces.FrustumMixed;
import net.vulkanmod.render.chunk.*;
import net.vulkanmod.render.chunk.build.RenderRegionBuilder;
import net.vulkanmod.render.chunk.build.TaskDispatcher;
import net.vulkanmod.render.chunk.frustum.VFrustum;
import net.vulkanmod.render.optimization.AdaptiveChunkUploadBudget;
import net.vulkanmod.render.chunk.util.AreaSetQueue;
import net.vulkanmod.render.chunk.util.ResettableQueue;
import net.vulkanmod.visuals.render.ShadowSectionBuilds;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import org.joml.FrustumIntersection;

public class SectionGraph {
    Minecraft minecraft;
    private final Level level;

    private final SectionGrid sectionGrid;
    private final ChunkAreaManager chunkAreaManager;
    private final TaskDispatcher taskDispatcher;
    private final ResettableQueue<RenderSection> sectionQueue = new ResettableQueue<>();
    private AreaSetQueue chunkAreaQueue;
    private short lastFrame = 0;

    private final ResettableQueue<RenderSection> blockEntitiesSections = new ResettableQueue<>();
    private final ResettableQueue<RenderSection> rebuildQueue = new ResettableQueue<>();

    private VFrustum frustum;

    public RenderRegionBuilder renderRegionCache;
    int nonEmptyChunks;

    public SectionGraph(Level level, SectionGrid sectionGrid, TaskDispatcher taskDispatcher) {
        this.level = level;
        this.sectionGrid = sectionGrid;
        this.chunkAreaManager = sectionGrid.getChunkAreaManager();
        this.taskDispatcher = taskDispatcher;

        this.chunkAreaQueue = new AreaSetQueue(sectionGrid.getChunkAreaManager().size);
        this.minecraft = Minecraft.getInstance();
        this.renderRegionCache = WorldRenderer.getInstance().renderRegionCache;
    }

    /**
     * 2026-10-31 (the user: Tensura's boss cutscenes showed only sky): the block holding the camera's position. Mods that move the camera
     * by overriding Camera.getPosition() only (Bosses Rise's cinematics) leave getBlockPosition() at the player's block; the search
     * started there, beside and behind the cinematic camera, and the frustum rejected it.
     */
    static BlockPos cameraBlock(Vec3 position) {
        return BlockPos.containing(position);
    }

    public void update(Camera camera, Frustum frustum, boolean spectator) {
        BlockPos blockpos = cameraBlock(camera.getPosition());

        this.minecraft.getProfiler().popPush("update");

        boolean spectatorInsideSolid = spectator && this.level.getBlockState(blockpos).isSolidRender(this.level, blockpos);
        boolean flag = SectionTraversalPolicy.shouldUseDirectionalCulling(this.minecraft.smartCull, spectatorInsideSolid, this.level.dimensionType().hasSkyLight());

        this.frustum = (((FrustumMixed) (frustum)).customFrustum()).offsetToFullyIncludeCameraCube(8);
        this.sectionGrid.updateFrustumVisibility(this.frustum);

        this.minecraft.getProfiler().push("partial_update");

        this.initUpdate();
        this.initializeQueueForFullUpdate(camera);

        if (flag) {
            this.updateRenderChunks();
            if (this.nonEmptyChunks == 0) {
                retryWithoutDirectionalCulling(camera);
            }
        } else {
            this.updateRenderChunksSpectator();
        }

        this.queueShadowCasters(camera.getPosition());
        this.scheduleRebuilds();

        this.minecraft.getProfiler().pop();
    }

    /**
     * 2026-12-07 (the user: "Fix the shadow map behind the player next", then the same for Vulkan Anchor's sun shadows): a shadow
     * map draws the compiled sections in its light's box, and the walk above builds only those the camera sees, so the map had
     * nothing behind the player or beside the view until they had looked there. The unbuilt sections ShadowSectionBuilds asks for
     * (a shader pack's map, Vulkan Anchor's close and near cascades) whose chunks are ready queue after the walk's own, so the
     * frame's rebuild budget serves what is on screen first. The sections are looked for at most every SHADOW_SCAN_NANOS
     * (ShadowSectionBuilds.collect) and kept in shadowPending between looks; every update queues those still unbuilt.
     */
    private void queueShadowCasters(Vec3 camera) {
        if (!ShadowSectionBuilds.any() || this.sectionGrid.sections == null) {
            this.shadowPending.clear();
            return;
        }
        long now = System.nanoTime();
        if (now - this.shadowScanNanos >= SHADOW_SCAN_NANOS) {
            this.shadowScanNanos = now;
            this.shadowPending.clear();
            ShadowSectionBuilds.collect(this.sectionGrid, camera.x, camera.z, this.shadowPending);
        }
        this.shadowPending.removeIf(s -> !s.isDirty());
        if (this.shadowPending.isEmpty()) return;
        ReferenceOpenHashSet<RenderSection> queued = new ReferenceOpenHashSet<>(this.rebuildQueue.size());
        for (int i = 0; i < this.rebuildQueue.size(); i++) queued.add(this.rebuildQueue.get(i));
        for (RenderSection s : this.shadowPending) {
            if (!queued.add(s)) continue;
            this.rebuildQueue.ensureCapacity(1);
            this.rebuildQueue.add(s);
        }
    }

    private static final long SHADOW_SCAN_NANOS = 250_000_000L;
    private final java.util.ArrayList<RenderSection> shadowPending = new java.util.ArrayList<>();
    private long shadowScanNanos;

    private void retryWithoutDirectionalCulling(Camera camera) {
        this.initUpdate();
        this.initializeQueueForFullUpdate(camera);
        this.updateRenderChunksSpectator();
    }

    private void initializeQueueForFullUpdate(Camera camera) {
        Vec3 vec3 = camera.getPosition();
        BlockPos blockpos = cameraBlock(vec3);
        RenderSection renderSection = this.sectionGrid.getSectionAtBlockPos(blockpos);

        if (renderSection == null) {
            boolean flag = blockpos.getY() > this.level.getMinBuildHeight();
            int y = flag ? this.level.getMaxBuildHeight() - 8 : this.level.getMinBuildHeight() + 8;
            int x = Mth.floor(vec3.x / 16.0D) * 16;
            int z = Mth.floor(vec3.z / 16.0D) * 16;

            int renderDistance = WorldRenderer.getInstance().getRenderDistance();
            int side = renderDistance * 2 + 1;

            this.sectionQueue.ensureCapacity(side * side);

            for (int x1 = -renderDistance; x1 <= renderDistance; ++x1) {
                for (int z1 = -renderDistance; z1 <= renderDistance; ++z1) {

                    RenderSection renderSection1 = this.sectionGrid.getSectionAtBlockPos(
                            x + SectionPos.sectionToBlockCoord(x1, 8), y, z + SectionPos.sectionToBlockCoord(z1, 8));
                    if (renderSection1 != null) {
                        initFirstNode(renderSection1, this.lastFrame);
                        this.sectionQueue.add(renderSection1);
                    }
                }
            }

        } else {
            initFirstNode(renderSection, this.lastFrame);

            this.sectionQueue.add(renderSection);
        }

    }

    private static void initFirstNode(RenderSection renderSection, short frame) {
        renderSection.mainDir = 7;
        renderSection.sourceDirs = (byte) (1 << 7);
        renderSection.directions = (byte) 0xFF;
        renderSection.setLastFrame(frame);
        renderSection.visibility |= INIT_VISIBILITY;
        renderSection.directionChanges = 0;
        renderSection.steps = 0;
    }

    private static final long INIT_VISIBILITY = computeInitVisibility();

    private static long computeInitVisibility() {
        long vis = 0;
        for (int dir = 0; dir < 6; dir++) {
            vis |= 1L << ((6 << 3) + dir);
            vis |= 1L << ((7 << 3) + dir);
        }

        return vis;
    }

    private void initUpdate() {
        this.resetUpdateQueues();

        this.lastFrame++;
        this.nonEmptyChunks = 0;
    }

    private void resetUpdateQueues() {
        this.chunkAreaQueue.clear();
        this.sectionGrid.getChunkAreaManager().resetQueues();
        this.sectionQueue.clear();
        this.blockEntitiesSections.clear();
        this.rebuildQueue.clear();
    }

    private void updateRenderChunks() {
        int maxDirectionsChanges = Initializer.CONFIG.advCulling - 1;

        while (this.sectionQueue.hasNext()) {
            RenderSection renderSection = this.sectionQueue.poll();

            if (notInFrustum(renderSection))
                continue;

            if (renderSection.directionChanges > maxDirectionsChanges)
                continue;

            if (!renderSection.isCompletelyEmpty()) {
                renderSection.getChunkArea().sectionQueue.add(renderSection);
                this.chunkAreaQueue.add(renderSection.getChunkArea());
                this.nonEmptyChunks++;
            }

            if (renderSection.containsBlockEntities()) {
                this.blockEntitiesSections.ensureCapacity(1);
                this.blockEntitiesSections.add(renderSection);
            }

            if (renderSection.isDirty()) {
                this.rebuildQueue.ensureCapacity(1);
                this.rebuildQueue.add(renderSection);
            }

            byte dirs = (byte) (renderSection.getVisibilityDirs() & renderSection.getDirections());

            visitAdjacentNodes(renderSection, dirs);
        }
    }

    private void scheduleRebuilds() {
        int maxScheduledRebuilds = AdaptiveChunkUploadBudget.chooseRebuildScheduleBudget(this.rebuildQueue.size());
        int scheduledRebuilds = 0, urgentRebuilds = 0;

        //2026-10-31 (doors late in Deceased): the sections the player changed first, outside the budget
        for (int i = 0; i < this.rebuildQueue.size(); i++) {
            RenderSection section = this.rebuildQueue.get(i);

            if (section.isUrgentRebuild() && section.rebuildChunkAsync(this.taskDispatcher, this.renderRegionCache)) {
                section.setNotDirty();
                urgentRebuilds++;
            }
        }

        for (int i = 0; i < this.rebuildQueue.size() && scheduledRebuilds < maxScheduledRebuilds; i++) {
            RenderSection section = this.rebuildQueue.get(i);

            if (section.isDirty() && section.rebuildChunkAsync(this.taskDispatcher, this.renderRegionCache)) {
                section.setNotDirty();
                scheduledRebuilds++;
            }
        }

        if (scheduledRebuilds + urgentRebuilds < this.rebuildQueue.size()) {
            WorldRenderer.getInstance().scheduleGraphUpdate();
        }

        this.rebuildQueue.clear();
    }

    private boolean notInFrustum(RenderSection renderSection) {
        byte frustumRes = renderSection.getChunkArea().inFrustum(renderSection.frustumIndex);
        if (frustumRes > FrustumIntersection.INTERSECT) {
            return true;
        } else if (frustumRes == FrustumIntersection.INTERSECT) {
            return !frustum.testFrustum(renderSection.xOffset, renderSection.yOffset, renderSection.zOffset,
                    renderSection.xOffset + 16, renderSection.yOffset + 16, renderSection.zOffset + 16);
        }
        return false;
    }

    private void visitAdjacentNodes(RenderSection renderSection, byte dirs) {
        dirs &= renderSection.adjDirs;

        this.sectionQueue.ensureCapacity(6);

        RenderSection relativeSection;

        relativeSection = renderSection.adjDown;
        checkToAdd(renderSection, relativeSection, (byte) GraphDirections.DOWN, (byte) GraphDirections.UP, dirs);

        relativeSection = renderSection.adjUp;
        checkToAdd(renderSection, relativeSection, (byte) GraphDirections.UP, (byte) GraphDirections.DOWN, dirs);

        relativeSection = renderSection.adjNorth;
        checkToAdd(renderSection, relativeSection, (byte) GraphDirections.NORTH, (byte) GraphDirections.SOUTH, dirs);

        relativeSection = renderSection.adjSouth;
        checkToAdd(renderSection, relativeSection, (byte) GraphDirections.SOUTH, (byte) GraphDirections.NORTH, dirs);

        relativeSection = renderSection.adjWest;
        checkToAdd(renderSection, relativeSection, (byte) GraphDirections.WEST, (byte) GraphDirections.EAST, dirs);

        relativeSection = renderSection.adjEast;
        checkToAdd(renderSection, relativeSection, (byte) GraphDirections.EAST, (byte) GraphDirections.WEST, dirs);
    }

    private void checkToAdd(RenderSection renderSection, RenderSection relativeSection, byte dir, byte opposite, byte dirs) {
        if ((dirs & (1 << dir)) != 0) {
            addNode(renderSection, relativeSection, dir, opposite);
        }
    }

    /**
     * The walk without directional culling: in dimensions without sky light (the Nether, the End), for a spectator inside a block, and
     * when the culled walk found nothing. 2026-11-24 (the user: "엔드 포탈이 렌더되지 않고 있어"): it never collected the block entity
     * sections, so no block entity was drawn there (End portals, gateways, chests, signs); it collects them as updateRenderChunks does.
     */
    private void updateRenderChunksSpectator() {
        while (this.sectionQueue.hasNext()) {
            RenderSection renderSection = this.sectionQueue.poll();

            if (notInFrustum(renderSection))
                continue;

            if (!renderSection.isCompletelyEmpty()) {
                renderSection.getChunkArea().sectionQueue.add(renderSection);
                this.chunkAreaQueue.add(renderSection.getChunkArea());
                this.nonEmptyChunks++;
            }

            if (renderSection.containsBlockEntities()) {
                this.blockEntitiesSections.ensureCapacity(1);
                this.blockEntitiesSections.add(renderSection);
            }

            if (renderSection.isDirty()) {
                this.rebuildQueue.ensureCapacity(1);
                this.rebuildQueue.add(renderSection);
            }

            byte dirs = (byte) (renderSection.adjDirs & renderSection.getDirections());

            visitAdjacentNodes(renderSection, dirs);
        }
    }

    private void addNode(RenderSection renderSection, RenderSection relativeSection, byte direction, byte opposite) {
        if (relativeSection.getLastFrame() != this.lastFrame) {
            relativeSection.setLastFrame(this.lastFrame);

            relativeSection.mainDir = direction;
            relativeSection.sourceDirs = (byte) (1 << direction);

            final byte steps = (byte) (renderSection.steps + 1);
            relativeSection.directionChanges = (byte) (steps < 10 ? 0 : 127);
            relativeSection.steps = steps;

            relativeSection.directions = (byte) (renderSection.directions & ~(1 << opposite));
            this.sectionQueue.add(relativeSection);
        }

        relativeSection.addDir(direction);

        boolean increase = (renderSection.sourceDirs & 1 << direction) == 0 && !renderSection.isCompletelyEmpty();
        byte dc = increase ? (byte) (renderSection.directionChanges + 1) : renderSection.directionChanges;

        relativeSection.directionChanges = dc < relativeSection.directionChanges ? dc : relativeSection.directionChanges;
    }

    public AreaSetQueue getChunkAreaQueue() {
        return this.chunkAreaQueue;
    }

    public ResettableQueue<RenderSection> getSectionQueue() {
        return this.sectionQueue;
    }

    public ResettableQueue<RenderSection> getBlockEntitiesSections() {
        return this.blockEntitiesSections;
    }

    public short getLastFrame() {
        return lastFrame;
    }

    public String getStatistics() {
        int totalSections = this.sectionGrid.getSectionCount();
        int sections = this.sectionQueue.size();
        int renderDistance = WorldRenderer.getInstance().getRenderDistance();
        String tasksInfo = this.taskDispatcher == null ? "null" : this.taskDispatcher.getStats();

        return String.format("Chunks: %d(%d)/%d D: %d, %s", this.nonEmptyChunks, sections, totalSections, renderDistance, tasksInfo);
    }

    public VFrustum getFrustum() {
        return this.frustum;
    }
}


