package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.client.renderer.oit.OitStage;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/**
 * Draws the marks of {@link Scorch}. A mark is a quad for each face of a block, with its own tile of pixels, far too much
 * to work out again for every frame: they are sent to the graphics card once, and again only when the ground they lie on
 * changes. Each frame then costs one draw for each mark, with a handful of numbers, and the shader picks the colours.
 *
 * <p>A shader pack draws with programs of its own, which only know plain textures. For those the colours are painted onto
 * textures first ({@link Painted}), again only when they change, and the pack lights them as it does the rest of the world.
 */
public final class ScorchRenderer implements FeatureRenderer<ScorchRenderer.Submit> {
    public static final FeatureRendererType<Submit> TYPE = FeatureRendererType.create("explosions_reimagined:scorch");

    public static final RenderPipeline PIPELINE = look()
        .withLocation(ExplosionsReimagined.id("pipeline/scorch"))
        .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
        .build();
    /** For the Improved Transparency option. */
    public static final OitPipelineSet SORTED = OitPipelineSet.builder("explosions_reimagined_scorch", look()).build();

    /** What shader packs need to know of each corner. The first three are as in {@link DefaultVertexFormat#POSITION_TEX_COLOR}. */
    static final VertexFormat PACK_FORMAT = VertexFormat.builder(0)
        .addAttribute("Position", GpuFormat.RGB32_FLOAT)
        .addAttribute("UV0", GpuFormat.RG32_FLOAT)
        .addAttribute("Color", GpuFormat.RGBA8_UNORM)
        .addAttribute("UV1", GpuFormat.RG16_SINT)
        .addAttribute("UV2", GpuFormat.RG16_SINT)
        .addAttribute("Normal", GpuFormat.RGBA8_SNORM)
        .addAttribute("mc_midTexCoord", GpuFormat.RG32_FLOAT)
        .addAttribute("at_tangent", GpuFormat.RGBA8_SNORM)
        .build();
    /** These two only stand for the pack's programs, see {@link IrisCompat}. Their own shaders never draw. */
    public static final RenderPipeline PACK_SOOT = forPack("pipeline/scorch_pack_soot");
    public static final RenderPipeline PACK_EMBERS = forPack("pipeline/scorch_pack_embers");
    public static final RenderPipeline PAINT_SOOT = paint().withLocation(ExplosionsReimagined.id("pipeline/scorch_paint_soot")).build();
    public static final RenderPipeline PAINT_EMBERS = paint().withLocation(ExplosionsReimagined.id("pipeline/scorch_paint_embers"))
        .withShaderDefine("EMBERS").build();
    /** Marks painted in a frame, at least: many at once take turns, so they don't make one frame long. */
    private static final int PAINTED_AT_ONCE = 4;

    private static RenderPipeline forPack(String name) {
        return look(PACK_FORMAT)
            .withLocation(ExplosionsReimagined.id(name))
            .withBindGroupLayout(BindGroupLayouts.LIGHTING)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER2)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .build();
    }

    private static RenderPipeline.Builder paint() {
        return RenderPipeline.builder()
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            .withVertexShader("core/screenquad")
            .withFragmentShader(ExplosionsReimagined.id("core/scorch_paint"))
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withColorTargetState(ColorTargetState.DEFAULT);
    }

    private static RenderPipeline.Builder look() {
        return look(DefaultVertexFormat.POSITION_TEX_COLOR);
    }

    private static RenderPipeline.Builder look(VertexFormat format) {
        return RenderPipeline.builder()
            .withBindGroupLayout(BindGroupLayouts.GLOBALS)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.FOG)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            .withVertexShader(ExplosionsReimagined.id("core/scorch"))
            .withFragmentShader(ExplosionsReimagined.id("core/scorch"))
            .withVertexBinding(0, format)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false));
    }

    /** The pixels of a mark's faces, {@link #ACROSS} tiles side by side, with smaller copies for when they are far away. */
    static final class Tiles {
        static final int ACROSS = 64;
        private static final int SIZES = 5;
        private final int rows;
        private final ByteBuffer[] sizes = new ByteBuffer[SIZES];

        Tiles(int count) {
            this.rows = Math.max((count + ACROSS - 1) / ACROSS, 1);
            for (int size = 0; size < SIZES; size++) {
                int side = Scorch.TILE >> size;
                this.sizes[size] = ByteBuffer.allocateDirect(ACROSS * side * this.rows * side * 4).order(ByteOrder.nativeOrder());
            }
        }

        void put(int tile, byte[] pixels) {
            for (int size = 0; size < SIZES; size++) {
                int side = Scorch.TILE >> size;
                for (int row = 0; row < side; row++) {
                    int to = ((tile / ACROSS * side + row) * ACROSS + tile % ACROSS) * side * 4;
                    this.sizes[size].put(to, pixels, row * side * 4, side * 4);
                }
                if (side > 1) {
                    pixels = halved(pixels, side / 2);
                }
            }
        }

        static byte[] halved(byte[] pixels, int side) {
            byte[] half = new byte[side * side * 4];
            int rowStride = side * 8;
            for (int y = 0; y < side; y++) {
                for (int x = 0; x < side; x++) {
                    int a = y * side * 16 + x * 8;
                    int b = a + 4;
                    int c = a + rowStride;
                    int d = c + 4;
                    int to = (y * side + x) * 4;
                    // Soot amount and shade average smoothly.
                    half[to] = (byte) (((pixels[a] & 0xFF) + (pixels[b] & 0xFF) + (pixels[c] & 0xFF) + (pixels[d] & 0xFF) + 2) / 4);
                    half[to + 3] = (byte) (((pixels[a + 3] & 0xFF) + (pixels[b + 3] & 0xFF) + (pixels[c + 3] & 0xFF) + (pixels[d + 3] & 0xFF) + 2) / 4);
                    // Ember veins are thin, so pure averaging washes them out at distance: blend the average with the peak
                    // and keep the hottest pixel's flicker phase rather than pulling phases toward one beat.
                    int ha = pixels[a + 1] & 0xFF;
                    int hb = pixels[b + 1] & 0xFF;
                    int hc = pixels[c + 1] & 0xFF;
                    int hd = pixels[d + 1] & 0xFF;
                    int hi = ha;
                    byte phase = pixels[a + 2];
                    if (hb > hi) {
                        hi = hb;
                        phase = pixels[b + 2];
                    }
                    if (hc > hi) {
                        hi = hc;
                        phase = pixels[c + 2];
                    }
                    if (hd > hi) {
                        hi = hd;
                        phase = pixels[d + 2];
                    }
                    int avg = (ha + hb + hc + hd + 2) / 4;
                    half[to + 1] = (byte) ((avg + hi + 1) / 2);
                    half[to + 2] = phase;
                }
            }
            return half;
        }
    }

    /** Finished colours for a shader pack's program, in the same sizes as the pixels they are made from. */
    private static final class Painted {
        private final GpuTexture texture;
        private final GpuTextureView view;
        private final GpuTextureView[] sizes;
        /** What it shows now, to tell when that is out of date. */
        private int step = -1;

        Painted(GpuTexture pixels) {
            this.texture = RenderSystem.getDevice().createTexture(() -> "Painted scorched ground",
                GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA8_UNORM, pixels.getWidth(0), pixels.getHeight(0), 1, Tiles.SIZES);
            this.view = RenderSystem.getDevice().createTextureView(this.texture);
            this.sizes = each(this.texture);
        }

        void paint(RenderPipeline pipeline, GpuTextureView[] pixels, GpuBufferSlice look, int step) {
            GpuSampler sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            for (int size = 0; size < Tiles.SIZES; size++) {
                try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
                    .createRenderPass(() -> "Paint scorched ground", this.sizes[size], Optional.empty())) {
                    pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
                    pass.setUniform("DynamicTransforms", look);
                    pass.setUniform("Sampler0", pixels[size], sampler);
                    pass.draw(3, 1, 0, 0);
                }
            }
            this.step = step;
        }

        void close() {
            closeAll(this.sizes);
            this.view.close();
            this.texture.close();
        }

        static GpuTextureView[] each(GpuTexture texture) {
            GpuTextureView[] sizes = new GpuTextureView[Tiles.SIZES];
            for (int size = 0; size < Tiles.SIZES; size++) {
                sizes[size] = RenderSystem.getDevice().createTextureView(texture, size, 1);
            }
            return sizes;
        }

        static void closeAll(GpuTextureView[] views) {
            for (GpuTextureView view : views) {
                view.close();
            }
        }
    }

    /** A mark's quads and pixels. Those waiting to be sent replace the ones on the graphics card at the next frame that shows them. */
    static final class Mesh {
        private @Nullable ByteBuffer waiting;
        private @Nullable Tiles waitingTiles;
        private @Nullable GpuBuffer buffer;
        private @Nullable GpuTexture texture;
        private @Nullable GpuTextureView view;
        private int quads;
        private int rows = 1;
        /** Whether its quads are in {@link #PACK_FORMAT}. */
        private boolean forPack;
        /** Only with a shader pack on. */
        private GpuTextureView @Nullable [] sizes;
        private @Nullable Painted soot;
        private @Nullable Painted embers;

        void replace(ByteBuffer vertices, boolean forPack) {
            this.waiting = vertices;
            this.forPack = forPack;
        }

        /** How many rows of tiles its texture has. */
        int rows() {
            return this.rows;
        }

        void replace(@Nullable Tiles tiles) {
            this.waitingTiles = tiles;
            if (tiles != null) {
                this.rows = tiles.rows;
            }
        }

        private void send() {
            ByteBuffer vertices = this.waiting;
            if (vertices != null) {
                this.waiting = null;
                this.closeBuffer();
                VertexFormat format = this.forPack ? PACK_FORMAT : DefaultVertexFormat.POSITION_TEX_COLOR;
                this.quads = vertices.remaining() / (format.getVertexSize() * 4);
                if (this.quads > 0) {
                    this.buffer = RenderSystem.getDevice().createBuffer(() -> "Scorched ground", GpuBuffer.USAGE_VERTEX, vertices);
                }
            }
            Tiles tiles = this.waitingTiles;
            if (tiles != null) {
                this.waitingTiles = null;
                this.closeTexture();
                GpuTexture made = RenderSystem.getDevice().createTexture(() -> "Scorched ground", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    GpuFormat.RGBA8_UNORM, Tiles.ACROSS * Scorch.TILE, tiles.rows * Scorch.TILE, 1, Tiles.SIZES);
                CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
                for (int size = 0; size < Tiles.SIZES; size++) {
                    encoder.writeToTexture(made, tiles.sizes[size], size, 0, 0, 0, made.getWidth(size), made.getHeight(size));
                }
                this.texture = made;
                this.view = RenderSystem.getDevice().createTextureView(made);
            }
            if (!this.forPack) {
                this.closePainted();
            }
        }

        /** @return whether there was anything to paint */
        private boolean paint(Submit submit) {
            if (this.texture == null || this.quads == 0) {
                return false;
            }
            int sootStep = submit.sootStep();
            int emberStep = submit.emberStep();
            if (emberStep < 0 && this.embers != null) {
                this.embers.close();
                this.embers = null;
            }
            boolean sootDue = this.soot == null || this.soot.step != sootStep;
            boolean embersDue = emberStep >= 0 && (this.embers == null || this.embers.step != emberStep);
            if (!sootDue && !embersDue) {
                return false;
            }
            if (this.sizes == null) {
                this.sizes = Painted.each(this.texture);
            }
            GpuBufferSlice look = submit.look(new Matrix4f(), new Vector3f());
            if (sootDue) {
                if (this.soot == null) {
                    this.soot = new Painted(this.texture);
                }
                this.soot.paint(PAINT_SOOT, this.sizes, look, sootStep);
            }
            if (embersDue) {
                if (this.embers == null) {
                    this.embers = new Painted(this.texture);
                }
                this.embers.paint(PAINT_EMBERS, this.sizes, look, emberStep);
            }
            return true;
        }

        void close() {
            this.waiting = null;
            this.waitingTiles = null;
            this.closeBuffer();
            this.closeTexture();
        }

        private void closeBuffer() {
            this.quads = 0;
            if (this.buffer != null) {
                this.buffer.close();
                this.buffer = null;
            }
        }

        private void closePainted() {
            if (this.sizes != null) {
                Painted.closeAll(this.sizes);
                this.sizes = null;
            }
            if (this.soot != null) {
                this.soot.close();
                this.soot = null;
            }
            if (this.embers != null) {
                this.embers.close();
                this.embers = null;
            }
        }

        private void closeTexture() {
            this.closePainted();
            if (this.view != null) {
                this.view.close();
                this.view = null;
            }
            if (this.texture != null) {
                this.texture.close();
                this.texture = null;
            }
        }
    }

    /**
     * @param offset where the mark's own origin is, seen from the camera
     * @param soot   its colour, and how much of it is left
     * @param embers their colour and strength
     */
    record Submit(Mesh mesh, Vector3f offset, Vector4f soot, Vector4f embers, float age, float emberTicks) implements SubmitNode {
        @Override
        public FeatureRendererType<Submit> featureType() {
            return TYPE;
        }

        /** What {@code scorch.vsh} says of DynamicTransforms. */
        private GpuBufferSlice look(Matrix4f view, Vector3f offset) {
            Matrix4f more = new Matrix4f().setColumn(0, this.embers).setColumn(1, new Vector4f(this.age, this.emberTicks, Tiles.ACROSS, this.mesh.rows));
            return RenderSystem.getDynamicUniforms().writeTransform(view, this.soot, offset, more);
        }

        /** Moves on whenever enough soot has worn off to see. */
        int sootStep() {
            return (int) ((1.0F - this.soot.w) * 128.0F);
        }

        /** Moves on with the flicker of the embers; -1 once they are out. */
        int emberStep() {
            return this.embers.w <= 0.0F ? -1 : (int) (this.age / 5.0F);
        }
    }

    /** Where each mark of a group is; for a shader pack, a second time for its embers. */
    private record Places(List<GpuBufferSlice> marks, List<GpuBufferSlice> embers) {
    }

    private final List<Places> groups = new ArrayList<>();
    /** Which mark's turn it is to be painted first. */
    private int turn;

    @Override
    public void prepareGroup(FeatureFrameContext context, List<Submit> submits, boolean strictlyOrdered) {
        // Off the face of the blocks a little, as the shadows of entities are.
        Matrix4f view = RenderSystem.getModelViewMatrixCopy();
        RenderSystem.getProjectionType().applyLayeringTransform(view, 1.0F);
        Places places = new Places(new ArrayList<>(submits.size()), new ArrayList<>());
        for (Submit submit : submits) {
            submit.mesh.send();
            RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).requestIndexCount(submit.mesh.quads * 6);
            if (!submit.mesh.forPack) {
                places.marks.add(submit.look(view, submit.offset));
            }
        }
        if (forPack(submits)) {
            this.paint(submits);
            // A little further off, as the pack's two programs may not put them at quite the same depth.
            Matrix4f above = RenderSystem.getModelViewMatrixCopy();
            RenderSystem.getProjectionType().applyLayeringTransform(above, 2.0F);
            for (Submit submit : submits) {
                places.marks.add(place(view, submit.offset));
                places.embers.add(place(above, submit.offset));
            }
        }
        this.groups.add(places);
    }

    /** All marks are made for the same thing, see {@link Scorch#extract}. */
    private static boolean forPack(List<Submit> submits) {
        return !submits.isEmpty() && submits.getFirst().mesh.forPack;
    }

    /** The pack's programs leave out ModelOffset, so it goes into the view. */
    private static GpuBufferSlice place(Matrix4f view, Vector3f offset) {
        return RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f(view).translate(offset), new Vector4f(1.0F), new Vector3f(), new Matrix4f());
    }

    private void paint(List<Submit> submits) {
        int most = Math.max(PAINTED_AT_ONCE, submits.size() / 8);
        int first = this.turn;
        for (int i = 0; i < submits.size() && most > 0; i++) {
            int at = (first + i) % submits.size();
            if (submits.get(at).mesh.paint(submits.get(at))) {
                most--;
                this.turn = at + 1;
            }
        }
    }

    @Override
    public void executeGroup(FeatureFrameContext context, @Nullable OitStage stage, RenderPass pass, int group, List<Submit> submits, boolean strictlyOrdered) {
        Places places = this.groups.get(group);
        if (!forPack(submits)) {
            begin(pass, stage == null ? PIPELINE : SORTED.getPipeline(stage));
            for (int i = 0; i < submits.size(); i++) {
                draw(pass, submits.get(i).mesh, submits.get(i).mesh.view, places.marks.get(i));
            }
        } else if (stage == null) {
            // Iris turns Improved Transparency off, so there are no other stages.
            GpuSampler smooth = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
            begin(pass, PACK_SOOT);
            pass.setUniform("Sampler2", context.lightmap(), smooth);
            for (int i = 0; i < submits.size(); i++) {
                Painted soot = submits.get(i).mesh.soot;
                draw(pass, submits.get(i).mesh, soot == null ? null : soot.view, places.marks.get(i));
            }
            if (submits.stream().anyMatch(submit -> submit.mesh.embers != null)) {
                begin(pass, PACK_EMBERS);
                pass.setUniform("Sampler2", context.lightmap(), smooth);
                for (int i = 0; i < submits.size(); i++) {
                    Painted embers = submits.get(i).mesh.embers;
                    draw(pass, submits.get(i).mesh, embers == null ? null : embers.view, places.embers.get(i));
                }
            }
        }
    }

    private static void begin(RenderPass pass, RenderPipeline pipeline) {
        pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
        RenderSystem.bindDefaultUniforms(pass);
    }

    private static void draw(RenderPass pass, Mesh mesh, @Nullable GpuTextureView texture, GpuBufferSlice place) {
        if (mesh.buffer != null && texture != null) {
            RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
            pass.setUniform("Sampler0", texture, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true));
            pass.setUniform("DynamicTransforms", place);
            pass.setVertexBuffer(0, mesh.buffer.slice());
            pass.setIndexBuffer(indices.getBuffer(), indices.type());
            pass.drawIndexed(mesh.quads * 6, 1, 0, 0, 0);
        }
    }

    @Override
    public void finishExecute(FeatureFrameContext context) {
        this.groups.clear();
    }
}
